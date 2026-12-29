use crate::acp::frame::RpcDispatch;
use crate::acp::proc::{
    AgyEvent, AgyProcess, StopOutcome, resolve_drop_credentials, validate_path_isolation,
};
use crate::acp::{
    build_initialize_request_json, build_permission_response_json, build_session_list_request_json,
    build_session_load_request_json, build_session_new_request_json,
    build_session_prompt_request_json, build_session_set_config_json,
};
use crate::config::{DAEMON_PROTOCOL_VERSION, ServeConfig};
use crate::diagnostics::{RecentLogBuffer, build_diagnostics_bundle};
use crate::executor::Executor;
use crate::ipc::app_ws::{
    ActiveTurnStatus, AppWsHub, EmergencyStopMode, EmergencyStopStage, RuntimeJson, TurnState,
    WsClientAction, bind_ws, generate_bearer_token, serve_app_ws, write_runtime_json_atomic,
};
#[cfg(unix)]
use crate::ipc::mcp_sock::{McpLineHandler, McpSockServer};
#[cfg(unix)]
use crate::mcp::McpRouter;
use crate::mcp::{detect_mcp_config_paths, merge_and_write_mcp_config_with_owner};
use crate::policy::{ActionDescriptor, ApprovalOutcome, PolicyEngine, unix_now_ms};
use crate::usage::{
    ContextWindowUsage, QuotaCache, TranscriptUsageStore, TurnUsage,
    extract_context_window_from_value, extract_step_usage_from_value,
    extract_turn_usage_from_acp_meta, merge_turn_usage,
};
use anyhow::Result;
use serde_json::Value;
use serde_json::value::RawValue;
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::{mpsc, watch};

#[derive(Debug)]
struct PendingPromptRequest {
    session_id: Option<String>,
    cwd: String,
    text: String,
    model: Option<String>,
    thought_level: Option<String>,
}

#[derive(Debug)]
enum PendingRpcKind {
    Initialize,
    SessionNew {
        pending_prompt_text: String,
        desired_model: Option<String>,
        desired_thought_level: Option<String>,
    },
    SessionPrePromptConfig {
        session_id: String,
        remaining_configs: Vec<(String, String)>,
        pending_prompt_text: String,
    },
    SessionPrompt {
        session_id: String,
    },
    SessionList {
        request_id: String,
    },
    SessionLoad {
        request_id: String,
        session_id: String,
    },
}

#[derive(Debug)]
struct AcpSessionState {
    next_rpc_id: u64,
    initialized: bool,
    init_in_flight: bool,
    active_session_id: Option<String>,
    loading_session_id: Option<String>,
    known_session_ids: HashSet<String>,
    pending_after_init: Option<PendingPromptRequest>,
    pending_list_requests: Vec<String>,
    pending_load_requests: Vec<(String, String, String)>,
    pending_rpcs: HashMap<u64, PendingRpcKind>,
    live_turn_session_id: Option<String>,
    live_turn_usage: TurnUsage,
    latest_context_windows: HashMap<String, ContextWindowUsage>,
}

impl Default for AcpSessionState {
    fn default() -> Self {
        Self {
            next_rpc_id: 1,
            initialized: false,
            init_in_flight: false,
            active_session_id: None,
            loading_session_id: None,
            known_session_ids: HashSet::new(),
            pending_after_init: None,
            pending_list_requests: Vec::new(),
            pending_load_requests: Vec::new(),
            pending_rpcs: HashMap::new(),
            live_turn_session_id: None,
            live_turn_usage: TurnUsage::default(),
            latest_context_windows: HashMap::new(),
        }
    }
}

impl AcpSessionState {
    fn alloc_id(&mut self) -> u64 {
        let id = self.next_rpc_id;
        self.next_rpc_id = self.next_rpc_id.saturating_add(1);
        id
    }

    fn reset(&mut self) {
        self.initialized = false;
        self.init_in_flight = false;
        self.active_session_id = None;
        self.loading_session_id = None;
        self.known_session_ids.clear();
        self.pending_after_init = None;
        self.pending_list_requests.clear();
        self.pending_load_requests.clear();
        self.pending_rpcs.clear();
        self.live_turn_session_id = None;
        self.live_turn_usage = TurnUsage::default();
        self.latest_context_windows.clear();
    }
}

async fn send_session_list(
    proc: &AgyProcess,
    hub: &AppWsHub,
    recent_logs: &RecentLogBuffer,
    acp_state: &mut AcpSessionState,
    request_id: String,
) {
    let id = acp_state.alloc_id();
    let payload = build_session_list_request_json(id);
    if let Err(err) = proc.send_json_line(&payload).await {
        hub.publish_rpc_result(
            request_id,
            "session_list".to_string(),
            false,
            serde_json::json!({ "error": err.to_string() }),
        );
        return;
    }
    acp_state
        .pending_rpcs
        .insert(id, PendingRpcKind::SessionList { request_id });
    recent_logs.push(format!("sent ACP session/list (id={id})"));
}

async fn send_session_load(
    proc: &AgyProcess,
    hub: &AppWsHub,
    recent_logs: &RecentLogBuffer,
    acp_state: &mut AcpSessionState,
    request_id: String,
    session_id: String,
    cwd: String,
) {
    let id = acp_state.alloc_id();
    let payload = build_session_load_request_json(id, &session_id, &cwd);
    if let Err(err) = proc.send_json_line(&payload).await {
        hub.publish_rpc_result(
            request_id,
            "session_load".to_string(),
            false,
            serde_json::json!({ "error": err.to_string() }),
        );
        return;
    }
    acp_state.loading_session_id = Some(session_id.clone());
    acp_state.live_turn_session_id = None;
    acp_state.live_turn_usage = TurnUsage::default();
    acp_state.latest_context_windows.remove(&session_id);
    acp_state.pending_rpcs.insert(
        id,
        PendingRpcKind::SessionLoad {
            request_id,
            session_id: session_id.clone(),
        },
    );
    recent_logs.push(format!(
        "sent ACP session/load (id={id}, session_id={session_id})"
    ));
}

fn extract_rpc_error_message(error: Option<&RawValue>) -> String {
    let Some(raw) = error else {
        return "unknown ACP RPC error".to_string();
    };
    if let Ok(val) = serde_json::from_str::<Value>(raw.get()) {
        if let Some(msg) = val.get("message").and_then(Value::as_str) {
            return msg.to_string();
        }
        return val.to_string();
    }
    raw.get().to_string()
}

async fn send_initialize(
    proc: &AgyProcess,
    acp_state: &mut AcpSessionState,
    recent_logs: &RecentLogBuffer,
) -> Result<()> {
    let id = acp_state.alloc_id();
    let payload = build_initialize_request_json(id);
    proc.send_json_line(&payload).await?;
    acp_state.init_in_flight = true;
    acp_state
        .pending_rpcs
        .insert(id, PendingRpcKind::Initialize);
    recent_logs.push(format!("sent ACP initialize (id={id})"));
    Ok(())
}

async fn dispatch_prompt_after_init(
    proc: &AgyProcess,
    hub: &AppWsHub,
    recent_logs: &RecentLogBuffer,
    acp_state: &mut AcpSessionState,
    req: PendingPromptRequest,
) {
    let PendingPromptRequest {
        session_id: requested_session_id,
        cwd,
        text,
        model,
        thought_level,
    } = req;
    let can_reuse = requested_session_id
        .as_deref()
        .is_some_and(|req| acp_state.known_session_ids.contains(req));

    if can_reuse && let Some(sid) = requested_session_id {
        acp_state.active_session_id = Some(sid.clone());
        send_session_prompt(proc, hub, recent_logs, acp_state, sid, text).await;
        return;
    }

    let id = acp_state.alloc_id();
    let payload = build_session_new_request_json(id, &cwd);
    if let Err(err) = proc.send_json_line(&payload).await {
        tracing::error!(error = %err, "failed to send ACP session/new");
        hub.update_active_turn(ActiveTurnStatus::default());
        hub.publish_error_event(
            "acp_send_failed",
            &format!("failed to send session/new: {err}"),
            true,
        );
        return;
    }

    acp_state.pending_rpcs.insert(
        id,
        PendingRpcKind::SessionNew {
            pending_prompt_text: text,
            desired_model: model,
            desired_thought_level: thought_level,
        },
    );
    recent_logs.push(format!("sent ACP session/new (id={id}, cwd={cwd})"));
    hub.update_active_turn(ActiveTurnStatus {
        state: TurnState::Running,
        session_id: None,
        turn_id: Some(format!("turn-{id}")),
        started_at_ms: Some(unix_now_ms()),
        step_count: Some(0),
        active_tool: None,
        cancel_requested: false,
    });
}

fn extract_current_config_value(result: Option<&Value>, config_id: &str) -> Option<String> {
    let opts = result?.get("configOptions")?.as_array()?;
    for opt in opts {
        let id = opt.get("id").and_then(Value::as_str).unwrap_or("");
        let cat = opt.get("category").and_then(Value::as_str).unwrap_or("");
        if id.eq_ignore_ascii_case(config_id) || cat.eq_ignore_ascii_case(config_id) {
            return opt
                .get("currentValue")
                .and_then(Value::as_str)
                .map(ToOwned::to_owned);
        }
    }
    None
}

async fn apply_pre_prompt_configs_or_send(
    proc: &AgyProcess,
    hub: &AppWsHub,
    recent_logs: &RecentLogBuffer,
    acp_state: &mut AcpSessionState,
    session_id: String,
    mut configs: Vec<(String, String)>,
    pending_prompt_text: String,
) {
    while !configs.is_empty() {
        let (config_id, value) = configs.remove(0);
        let rpc_id = acp_state.alloc_id();
        let line = build_session_set_config_json(rpc_id, &session_id, &config_id, &value);
        match proc.send_json_line(&line).await {
            Ok(()) => {
                recent_logs.push(format!(
                    "ACP pre-prompt session/set_config_option sent (id={rpc_id}, session_id={session_id}, {config_id}={value})"
                ));
                acp_state.pending_rpcs.insert(
                    rpc_id,
                    PendingRpcKind::SessionPrePromptConfig {
                        session_id,
                        remaining_configs: configs,
                        pending_prompt_text,
                    },
                );
                return;
            }
            Err(err) => {
                recent_logs.push(format!(
                    "ACP pre-prompt set_config failed to send ({config_id}={value}): {err}"
                ));
            }
        }
    }
    send_session_prompt(
        proc,
        hub,
        recent_logs,
        acp_state,
        session_id,
        pending_prompt_text,
    )
    .await;
}

async fn send_session_prompt(
    proc: &AgyProcess,
    hub: &AppWsHub,
    recent_logs: &RecentLogBuffer,
    acp_state: &mut AcpSessionState,
    session_id: String,
    text: String,
) {
    let id = acp_state.alloc_id();
    let turn_id = format!("turn-{id}");
    let payload = build_session_prompt_request_json(id, &session_id, &text);
    if let Err(err) = proc.send_json_line(&payload).await {
        tracing::error!(error = %err, "failed to send ACP session/prompt");
        hub.update_active_turn(ActiveTurnStatus {
            state: TurnState::Idle,
            session_id: Some(session_id),
            ..ActiveTurnStatus::default()
        });
        hub.publish_error_event(
            "acp_send_failed",
            &format!("failed to send session/prompt: {err}"),
            true,
        );
        return;
    }

    acp_state.live_turn_session_id = Some(session_id.clone());
    acp_state.live_turn_usage = TurnUsage::default();
    acp_state.pending_rpcs.insert(
        id,
        PendingRpcKind::SessionPrompt {
            session_id: session_id.clone(),
        },
    );
    recent_logs.push(format!(
        "sent ACP session/prompt (id={id}, session_id={session_id})"
    ));
    hub.update_active_turn(ActiveTurnStatus {
        state: TurnState::Running,
        session_id: Some(session_id),
        turn_id: Some(turn_id),
        started_at_ms: Some(unix_now_ms()),
        step_count: Some(1),
        active_tool: None,
        cancel_requested: false,
    });
}

/// Prefer the unprivileged sibling `agyd` binary beside `agy_bin` (e.g. `/data/local/tmp/agyd/bin/agyd`)
/// because `/data/adb/...` is `0700` root-only and cannot be executed by the dropped UID running `agy`.
fn resolve_mcp_bridge_bin(cfg: &ServeConfig) -> PathBuf {
    cfg.agy_bin
        .parent()
        .map(|p| p.join("agyd"))
        .filter(|p| p.exists())
        .or_else(|| {
            let managed = PathBuf::from("/data/local/tmp/agyd/bin/agyd");
            managed.exists().then_some(managed)
        })
        .or_else(|| std::env::current_exe().ok())
        .unwrap_or_else(|| PathBuf::from("/data/local/tmp/agyd/bin/agyd"))
}

/// Extracted fields from an incoming `agy` `session/request_permission` ServerRequest.
#[derive(Debug, Clone)]
pub struct ParsedPermissionRequest {
    pub action: ActionDescriptor,
    pub allow_option_id: Option<String>,
    pub options: Vec<crate::policy::ApprovalOption>,
    pub is_question: bool,
}

/// Tolerantly parse `agy`'s `session/request_permission` params without breaking on schema drift.
pub fn parse_permission_request_params(params: Option<&RawValue>) -> ParsedPermissionRequest {
    let val: Value = params
        .and_then(|raw| serde_json::from_str(raw.get()).ok())
        .unwrap_or(Value::Null);

    let session_id = val
        .get("sessionId")
        .or_else(|| val.get("session_id"))
        .and_then(Value::as_str)
        .map(ToOwned::to_owned);

    let turn_id = val
        .get("turnId")
        .or_else(|| val.get("turn_id"))
        .and_then(Value::as_str)
        .map(ToOwned::to_owned);

    let tool_call = val.get("toolCall").or_else(|| val.get("tool_call"));
    let raw_input = tool_call.and_then(|tc| tc.get("rawInput").or_else(|| tc.get("arguments")));

    let tool_name = tool_call
        .and_then(|tc| {
            tc.get("title")
                .or_else(|| tc.get("name"))
                .or_else(|| tc.get("kind"))
        })
        .or_else(|| val.get("tool"))
        .and_then(Value::as_str)
        .unwrap_or("agy_tool_permission")
        .to_string();

    let question_text = raw_input
        .and_then(|inp| {
            inp.get("question")
                .or_else(|| inp.get("prompt"))
                .or_else(|| inp.get("message"))
                .or_else(|| inp.get("CommandLine"))
                .or_else(|| inp.get("command"))
                .and_then(Value::as_str)
        })
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);

    let base_summary = tool_call
        .and_then(|tc| tc.get("description").or_else(|| tc.get("title")))
        .or_else(|| val.get("summary"))
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(ToOwned::to_owned);

    let summary = match (base_summary, question_text) {
        (Some(base), Some(q)) if !base.contains(&q) && q != base => format!("{base}\n{q}"),
        (Some(base), _) => base,
        (None, Some(q)) => q,
        (None, None) => format!("ACP permission request for `{tool_name}`"),
    };

    let target_package = raw_input
        .and_then(|inp| inp.get("package_name").or_else(|| inp.get("packageName")))
        .and_then(Value::as_str)
        .map(ToOwned::to_owned);

    let argv = extract_argv_from_value(raw_input.unwrap_or(&val));

    let options: Vec<crate::policy::ApprovalOption> = val
        .get("options")
        .and_then(Value::as_array)
        .map(|opts| {
            opts.iter()
                .filter_map(|opt| {
                    let option_id = opt
                        .get("optionId")
                        .or_else(|| opt.get("id"))
                        .and_then(Value::as_str)?
                        .trim()
                        .to_string();
                    if option_id.is_empty() {
                        return None;
                    }
                    let label = opt
                        .get("name")
                        .or_else(|| opt.get("label"))
                        .or_else(|| opt.get("title"))
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .unwrap_or(&option_id)
                        .to_string();
                    let kind = opt
                        .get("kind")
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(ToOwned::to_owned);
                    let description = opt
                        .get("description")
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(ToOwned::to_owned);
                    Some(crate::policy::ApprovalOption {
                        option_id,
                        label,
                        kind,
                        description,
                    })
                })
                .collect()
        })
        .unwrap_or_default();

    let allow_option_id = options
        .iter()
        .find(|opt| {
            opt.kind
                .as_deref()
                .map(|k| {
                    let kl = k.to_ascii_lowercase();
                    kl == "allow_once" || kl == "allowonce"
                })
                .unwrap_or(false)
        })
        .or_else(|| {
            options.iter().find(|opt| {
                opt.kind
                    .as_deref()
                    .map(|k| {
                        let kl = k.to_ascii_lowercase();
                        kl.contains("allow") || kl.contains("approve") || kl.contains("accept")
                    })
                    .unwrap_or(false)
            })
        })
        .or_else(|| {
            options.iter().find(|opt| {
                let id_l = opt.option_id.to_ascii_lowercase();
                let lbl_l = opt.label.to_ascii_lowercase();
                id_l == "allow_once"
                    || id_l == "once"
                    || id_l.contains("allow")
                    || id_l.contains("approve")
                    || id_l.contains("proceed")
                    || id_l.contains("confirm")
                    || id_l.contains("accept")
                    || id_l == "yes"
                    || lbl_l.contains("allow")
                    || lbl_l.contains("approve")
                    || lbl_l.contains("proceed")
                    || lbl_l.contains("confirm")
                    || opt.label.contains("允许")
                    || opt.label.contains("批准")
                    || opt.label.contains("确认")
                    || opt.label.contains("继续")
            })
        })
        .map(|opt| opt.option_id.clone());

    let tool_lower = tool_name.to_ascii_lowercase();
    let kind_lower = tool_call
        .and_then(|tc| tc.get("kind"))
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_ascii_lowercase();

    let is_explicit_question_tool = tool_lower.contains("ask_question")
        || tool_lower.contains("ask_user")
        || tool_lower == "question"
        || tool_lower.contains("user_question")
        || kind_lower == "question"
        || kind_lower == "ask_question"
        || kind_lower == "ask_user"
        || raw_input
            .and_then(|inp| inp.get("questions").or_else(|| inp.get("question")))
            .is_some();

    let is_action_or_tool_permission = argv.is_some()
        || target_package.is_some()
        || matches!(
            kind_lower.as_str(),
            "execute"
                | "edit"
                | "write"
                | "delete"
                | "fetch"
                | "read"
                | "search"
                | "think"
                | "mcp"
                | "shell"
                | "command"
        )
        || tool_lower.contains("shell")
        || tool_lower.contains("command")
        || tool_lower.contains("run_")
        || tool_lower.contains("mcp")
        || tool_lower.contains("write")
        || tool_lower.contains("edit")
        || tool_lower.contains("delete");

    let has_standard_permission_kind = options.iter().any(|opt| {
        let kind_match = opt
            .kind
            .as_deref()
            .map(|k| {
                let kl = k.to_ascii_lowercase();
                kl.contains("allow")
                    || kl.contains("approve")
                    || kl.contains("reject")
                    || kl.contains("deny")
                    || kl.contains("accept")
                    || kl.contains("cancel")
                    || kl.contains("proceed")
            })
            .unwrap_or(false);
        let id_match = {
            let il = opt.option_id.to_ascii_lowercase();
            il.contains("allow")
                || il.contains("approve")
                || il.contains("reject")
                || il.contains("deny")
                || il.contains("accept")
                || il.contains("proceed")
                || il.contains("confirm")
                || il.contains("cancel")
                || il == "once"
                || il == "always"
                || il == "yes"
                || il == "no"
        };
        let label_match = {
            let ll = opt.label.to_ascii_lowercase();
            ll.contains("allow")
                || ll.contains("approve")
                || ll.contains("reject")
                || ll.contains("deny")
                || ll.contains("proceed")
                || opt.label.contains("允许")
                || opt.label.contains("批准")
                || opt.label.contains("拒绝")
                || opt.label.contains("取消")
        };
        kind_match || id_match || label_match
    });

    let is_question = is_explicit_question_tool
        || (!is_action_or_tool_permission && options.len() >= 2 && !has_standard_permission_kind);

    ParsedPermissionRequest {
        action: ActionDescriptor {
            session_id,
            turn_id,
            tool_name,
            summary,
            target_package,
            foreground_package: None,
            argv,
            read_only_hint: false,
        },
        allow_option_id,
        options,
        is_question,
    }
}

fn extract_argv_from_value(val: &Value) -> Option<Vec<String>> {
    if let Some(arr) = val.get("argv").and_then(Value::as_array) {
        let items: Vec<String> = arr
            .iter()
            .filter_map(|v| v.as_str().map(ToOwned::to_owned))
            .collect();
        if !items.is_empty() {
            return Some(items);
        }
    }
    if let Some(prog) = val.get("program").and_then(Value::as_str) {
        let mut out = vec![prog.to_string()];
        if let Some(args) = val.get("args").and_then(Value::as_array) {
            for a in args {
                if let Some(s) = a.as_str() {
                    out.push(s.to_string());
                }
            }
        }
        return Some(out);
    }
    None
}

/// Run the full `agyd serve` orchestration loop until shutdown signal arrives.
pub async fn run_serve(
    #[allow(unused_mut)] mut cfg: ServeConfig,
    executor: Arc<dyn Executor>,
    mut shutdown_rx: watch::Receiver<bool>,
) -> Result<()> {
    validate_path_isolation(&cfg.tmp_dir, &cfg.work_dir)?;
    let drop_creds = resolve_drop_credentials(&cfg)?;

    let recent_logs = Arc::new(RecentLogBuffer::default());
    recent_logs.push(format!(
        "starting agyd serve backend={} drop_uid={} drop_gid={} ({})",
        executor.backend_name(),
        drop_creds.uid,
        drop_creds.gid,
        drop_creds.source
    ));

    let policy = Arc::new(PolicyEngine::new(Duration::from_secs(
        cfg.approval_timeout_secs,
    )));
    let token = match cfg.ws_token.clone() {
        Some(t) => t,
        None => generate_bearer_token()?,
    };

    let pending_policy = Arc::clone(&policy);
    let hub = Arc::new(AppWsHub::new(
        token.clone(),
        cfg.allowed_origins.clone(),
        cfg.allow_missing_origin,
        cfg.ring_capacity,
        Arc::new(move || pending_policy.pending_snapshots()),
    ));
    hub.set_quota_query_enabled(!cfg.is_gemini_api_key_mode());
    let quota_cache = Arc::new(QuotaCache::default());
    let usage_store = Arc::new(TranscriptUsageStore::new());

    // Bind configured WebSocket listener (default 127.0.0.1:0) and atomically write runtime.json.
    let (ws_listener, ws_addr) = bind_ws(&cfg.ws_bind, cfg.ws_port).await?;
    let runtime_info = RuntimeJson {
        port: ws_addr.port(),
        token,
        pid: std::process::id(),
        daemon_protocol_version: DAEMON_PROTOCOL_VERSION,
    };
    write_runtime_json_atomic(&cfg.runtime_json, &runtime_info, cfg.app_uid, cfg.app_gid)?;
    tracing::info!(
        addr = %ws_addr,
        runtime_json = %cfg.runtime_json.display(),
        "published WebSocket runtime.json atomically"
    );
    recent_logs.push(format!("WS listening on {ws_addr}"));

    let (ws_action_tx, mut ws_action_rx) = mpsc::channel::<WsClientAction>(64);
    let ws_task = tokio::spawn(serve_app_ws(
        ws_listener,
        Arc::clone(&hub),
        ws_action_tx,
        shutdown_rx.clone(),
    ));

    #[cfg(windows)]
    let _webui_task = if cfg.webui_port > 0 {
        let webui_state = Arc::new(crate::webui::WebUiState::new(
            &cfg,
            Arc::clone(&hub),
            ws_addr,
            cfg.webui_port,
        ));
        if !cfg.no_tray {
            let (tray_shutdown_tx, _) = watch::channel(false);
            crate::tray::spawn_tray_thread(Arc::clone(&webui_state), tray_shutdown_tx);
        }
        recent_logs.push(format!("WebUI listening on 127.0.0.1:{}", cfg.webui_port));
        Some(tokio::spawn(crate::webui::serve_webui(
            webui_state,
            shutdown_rx.clone(),
        )))
    } else {
        None
    };

    // Start `mcp.sock` server and Android DNS bridge on Unix hosts only; on Windows remote PC
    // hosting, `agy.exe` uses native Windows networking and the user's existing `~/.gemini/config/mcp_config.json`.
    #[cfg(unix)]
    let mcp_task = {
        let mcp_router = Arc::new(McpRouter::new(
            Arc::clone(&policy),
            Arc::clone(&hub),
            Arc::clone(&executor),
        ));
        let mcp_handler: McpLineHandler = Arc::new(move |line: Vec<u8>| {
            let router = Arc::clone(&mcp_router);
            Box::pin(async move { router.handle_jsonrpc_line(&line).await })
        });
        let mcp_server = McpSockServer::new(cfg.mcp_sock.clone(), drop_creds.uid);
        let task = tokio::spawn(mcp_server.run(mcp_handler, shutdown_rx.clone()));

        let agyd_mcp_bin = resolve_mcp_bridge_bin(&cfg);
        let mcp_probe =
            detect_mcp_config_paths(&cfg.home_dir, &cfg.work_dir, &agyd_mcp_bin, &cfg.mcp_sock);
        match merge_and_write_mcp_config_with_owner(
            &mcp_probe.recommended_path,
            &agyd_mcp_bin,
            &cfg.mcp_sock,
            Some((drop_creds.uid, drop_creds.gid)),
        ) {
            Ok(res) => {
                tracing::info!(
                    path = %res.target_path.display(),
                    agyd_bin = %agyd_mcp_bin.display(),
                    "ensured agyd MCP server registration in mcp_config.json"
                );
                recent_logs.push(format!(
                    "ensured agyd MCP server in {}",
                    res.target_path.display()
                ));
            }
            Err(err) => {
                tracing::warn!(error = %err, "failed to auto-register agyd MCP server in mcp_config.json");
                recent_logs.push(format!("auto-register mcp_config.json failed: {err}"));
            }
        }

        // Android has no /etc/resolv.conf for musl `agy`: when no user proxy is configured,
        // route agy egress through a strictly-loopback CONNECT bridge that resolves via agyd.
        if cfg.http_proxy.is_none() && cfg.https_proxy.is_none() && cfg.all_proxy.is_none() {
            match crate::netbridge::start(shutdown_rx.clone()).await {
                Ok(port) => {
                    let url = format!("http://127.0.0.1:{port}");
                    cfg.http_proxy = Some(url.clone());
                    cfg.https_proxy = Some(url);
                    tracing::info!(port, "loopback DNS CONNECT bridge enabled for agy");
                    recent_logs.push(format!("loopback DNS bridge on 127.0.0.1:{port}"));
                }
                Err(err) => {
                    tracing::warn!(error = %err, "failed to start loopback DNS bridge");
                }
            }
        }
        task
    };
    #[cfg(not(unix))]
    let mcp_task = tokio::spawn(async { Ok::<(), anyhow::Error>(()) });

    // Spawn `agy acp --stdio` (if binary is present; otherwise stay alive in degraded mode for diagnostics).
    let (agy_proc, mut agy_rx) = match AgyProcess::spawn(&cfg) {
        Ok((proc, rx)) => (Some(Arc::new(proc)), Some(rx)),
        Err(err) => {
            tracing::error!(
                error = %err,
                agy_bin = %cfg.agy_bin.display(),
                "failed to spawn agy acp --stdio; daemon remains online for diagnostics"
            );
            recent_logs.push(format!("agy spawn failed: {err}"));
            hub.publish_error_event(
                "agy_spawn_failed",
                &format!("failed to spawn agy: {err}"),
                true,
            );
            (None, None)
        }
    };

    let cancel_grace = Duration::from_millis(cfg.cancel_grace_ms);
    let mut acp_state = AcpSessionState::default();

    if let Some(proc) = &agy_proc
        && let Err(err) = send_initialize(proc, &mut acp_state, &recent_logs).await
    {
        tracing::warn!(error = %err, "failed to send initial ACP initialize");
        recent_logs.push(format!("initial ACP initialize failed: {err}"));
    }

    loop {
        tokio::select! {
            _ = shutdown_rx.changed() => {
                if *shutdown_rx.borrow() {
                    tracing::info!("shutdown signal received; orchestrating graceful stop");
                    recent_logs.push("shutdown signal received".to_string());
                    break;
                }
            }
            Some(action) = ws_action_rx.recv() => {
                handle_ws_action(
                    action,
                    &cfg,
                    &policy,
                    &hub,
                    &executor,
                    &recent_logs,
                    &quota_cache,
                    &usage_store,
                    agy_proc.as_ref(),
                    &mut acp_state,
                    cancel_grace,
                ).await;
            }
            maybe_ev = recv_optional_agy(&mut agy_rx) => {
                let Some(ev) = maybe_ev else {
                    agy_rx = None;
                    continue;
                };
                handle_agy_event(
                    ev,
                    &cfg,
                    &policy,
                    &hub,
                    &recent_logs,
                    &usage_store,
                    agy_proc.as_ref(),
                    &mut acp_state,
                ).await;
            }
        }
    }

    let cancelled = policy.cancel_all();
    for id in cancelled {
        hub.publish_approval_resolved(id, ApprovalOutcome::Cancelled);
    }
    let _ = executor.cancel_active().await;

    if let Some(proc) = &agy_proc {
        let active_session = hub.active_turn().session_id;
        let outcome = proc
            .graceful_stop(active_session.as_deref(), cancel_grace)
            .await;
        tracing::info!(?outcome, "agy child process stopped");
    }

    let _ = ws_task.await;
    let _ = mcp_task.await;
    Ok(())
}

async fn recv_optional_agy(rx: &mut Option<mpsc::Receiver<AgyEvent>>) -> Option<AgyEvent> {
    match rx {
        Some(channel) => channel.recv().await,
        None => std::future::pending().await,
    }
}

#[allow(clippy::too_many_arguments)]
async fn handle_ws_action(
    action: WsClientAction,
    cfg: &ServeConfig,
    policy: &Arc<PolicyEngine>,
    hub: &Arc<AppWsHub>,
    executor: &Arc<dyn Executor>,
    recent_logs: &Arc<RecentLogBuffer>,
    quota_cache: &Arc<QuotaCache>,
    usage_store: &Arc<TranscriptUsageStore>,
    agy_proc: Option<&Arc<AgyProcess>>,
    acp_state: &mut AcpSessionState,
    cancel_grace: Duration,
) {
    match action {
        WsClientAction::ApprovalResponse {
            approval_id,
            decision,
            selected_option_id,
            reason,
        } => {
            let resolved = policy.resolve_with_option(
                &approval_id,
                decision.clone(),
                selected_option_id.clone(),
                reason.clone(),
            );
            recent_logs.push(format!(
                "approval_response id={approval_id} decision={decision:?} option={selected_option_id:?} resolved={resolved}"
            ));
            tracing::info!(
                approval_id,
                ?decision,
                ?selected_option_id,
                ?reason,
                resolved,
                "processed client approval_response"
            );
        }
        WsClientAction::EmergencyStop {
            request_id,
            session_id,
            turn_id,
            mode,
            reason,
        } => {
            recent_logs.push(format!(
                "emergency_stop request_id={request_id} mode={mode:?}"
            ));
            tracing::warn!(
                request_id,
                ?session_id,
                ?turn_id,
                ?mode,
                ?reason,
                "executing emergency stop"
            );

            let current = hub.active_turn();
            let effective_session = session_id.or(current.session_id.clone());
            let effective_turn = turn_id.or(current.turn_id.clone());

            let cancelled_ids = if let Some(sid) = effective_session.as_deref() {
                policy.cancel_session(sid)
            } else {
                policy.cancel_all()
            };
            for id in cancelled_ids {
                hub.publish_approval_resolved(id, ApprovalOutcome::Cancelled);
            }

            if !current.has_active_turn()
                && !matches!(mode, EmergencyStopMode::ForceKillProcessGroup)
            {
                hub.publish_emergency_stop_ack(
                    request_id,
                    effective_session,
                    effective_turn,
                    EmergencyStopStage::NoActiveTurn,
                    true,
                    Some("no active turn running".to_string()),
                );
                return;
            }

            hub.update_active_turn(ActiveTurnStatus {
                state: TurnState::Cancelling,
                session_id: effective_session.clone(),
                turn_id: effective_turn.clone(),
                cancel_requested: true,
                ..current
            });

            let hub = Arc::clone(hub);
            let executor = Arc::clone(executor);
            let agy_opt = agy_proc.cloned();
            tokio::spawn(async move {
                if let (Some(proc), Some(sid)) = (&agy_opt, effective_session.as_deref()) {
                    if let Err(err) = proc.send_session_cancel(sid).await {
                        tracing::warn!(error = %err, "failed to send ACP session/cancel during emergency stop");
                    } else {
                        hub.publish_emergency_stop_ack(
                            request_id.clone(),
                            effective_session.clone(),
                            effective_turn.clone(),
                            EmergencyStopStage::AcpCancelSent,
                            false,
                            None,
                        );
                    }
                }

                if matches!(mode, EmergencyStopMode::CancelTurn) {
                    hub.publish_emergency_stop_ack(
                        request_id.clone(),
                        effective_session.clone(),
                        effective_turn.clone(),
                        EmergencyStopStage::GracePeriodWaiting,
                        false,
                        None,
                    );
                    tokio::time::sleep(cancel_grace).await;
                }

                let cancelled_exec = executor.cancel_active().await;
                if cancelled_exec > 0 {
                    tracing::warn!(
                        cancelled_exec,
                        "cancelled active executor tasks during emergency stop"
                    );
                }

                if matches!(mode, EmergencyStopMode::ForceKillProcessGroup)
                    && let Some(proc) = &agy_opt
                {
                    hub.publish_emergency_stop_ack(
                        request_id.clone(),
                        effective_session.clone(),
                        effective_turn.clone(),
                        EmergencyStopStage::SigtermPgid,
                        false,
                        None,
                    );
                    let outcome = proc
                        .terminate_process_group(Duration::from_millis(1500))
                        .await;
                    if matches!(outcome, StopOutcome::KilledSigkill) {
                        hub.publish_emergency_stop_ack(
                            request_id.clone(),
                            effective_session.clone(),
                            effective_turn.clone(),
                            EmergencyStopStage::SigkillPgid,
                            false,
                            None,
                        );
                    }
                }

                hub.update_active_turn(ActiveTurnStatus {
                    state: TurnState::Idle,
                    session_id: effective_session.clone(),
                    ..ActiveTurnStatus::default()
                });
                hub.publish_emergency_stop_ack(
                    request_id,
                    effective_session,
                    effective_turn,
                    EmergencyStopStage::Settled,
                    true,
                    Some("emergency stop completed".to_string()),
                );
            });
        }
        WsClientAction::ExportDiagnostics { request_id } => {
            let snap = hub.status_snapshot();
            let logs = recent_logs.snapshot();
            let bundle = build_diagnostics_bundle(
                cfg,
                snap.agy_version,
                executor.backend_name(),
                snap.active_turn,
                &logs,
            );
            let payload = serde_json::to_value(bundle).unwrap_or(Value::Null);
            hub.publish_rpc_result(request_id, "export_diagnostics".to_string(), true, payload);
        }
        WsClientAction::McpConfigProbe { request_id } => {
            let bridge_bin = resolve_mcp_bridge_bin(cfg);
            let probe =
                detect_mcp_config_paths(&cfg.home_dir, &cfg.work_dir, &bridge_bin, &cfg.mcp_sock);
            let payload = serde_json::to_value(probe).unwrap_or(Value::Null);
            hub.publish_rpc_result(request_id, "mcp_config_probe".to_string(), true, payload);
        }
        WsClientAction::McpConfigApply {
            request_id,
            target_path,
        } => {
            let bridge_bin = resolve_mcp_bridge_bin(cfg);
            let owner = resolve_drop_credentials(cfg).ok().map(|c| (c.uid, c.gid));
            let probe =
                detect_mcp_config_paths(&cfg.home_dir, &cfg.work_dir, &bridge_bin, &cfg.mcp_sock);
            let target = target_path
                .map(PathBuf::from)
                .unwrap_or(probe.recommended_path);
            match merge_and_write_mcp_config_with_owner(&target, &bridge_bin, &cfg.mcp_sock, owner)
            {
                Ok(res) => {
                    recent_logs.push(format!("merged mcp_config.json at {}", target.display()));
                    hub.publish_rpc_result(
                        request_id,
                        "mcp_config_apply".to_string(),
                        true,
                        serde_json::to_value(res).unwrap_or(Value::Null),
                    );
                }
                Err(err) => {
                    hub.publish_rpc_result(
                        request_id,
                        "mcp_config_apply".to_string(),
                        false,
                        serde_json::json!({ "error": err.to_string() }),
                    );
                }
            }
        }
        WsClientAction::Prompt {
            session_id,
            work_dir,
            text,
            model,
            thought_level,
        } => {
            let trimmed = text.trim();
            if trimmed.is_empty() {
                return;
            }
            let Some(proc) = agy_proc else {
                hub.publish_error_event(
                    "agy_not_running",
                    "agy acp process is not running; restart daemon or verify agy installation",
                    true,
                );
                return;
            };
            if hub.has_active_turn() {
                hub.publish_error_event(
                    "turn_already_running",
                    "A turn is already in progress; wait for it to finish or tap Stop.",
                    true,
                );
                return;
            }

            let effective_cwd = work_dir
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
                .unwrap_or_else(|| cfg.work_dir.to_string_lossy().into_owned());
            let clean_model = model
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            let clean_thought = thought_level
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned);
            let req = PendingPromptRequest {
                session_id,
                cwd: effective_cwd,
                text: trimmed.to_string(),
                model: clean_model,
                thought_level: clean_thought,
            };

            if !acp_state.initialized {
                acp_state.pending_after_init = Some(req);
                if !acp_state.init_in_flight
                    && let Err(err) = send_initialize(proc, acp_state, recent_logs).await
                {
                    acp_state.pending_after_init = None;
                    hub.publish_error_event(
                        "acp_initialize_failed",
                        &format!("failed to send ACP initialize: {err}"),
                        true,
                    );
                    return;
                }
                hub.update_active_turn(ActiveTurnStatus {
                    state: TurnState::Running,
                    session_id: acp_state.active_session_id.clone(),
                    turn_id: None,
                    started_at_ms: Some(unix_now_ms()),
                    step_count: Some(0),
                    active_tool: None,
                    cancel_requested: false,
                });
                return;
            }

            dispatch_prompt_after_init(proc, hub, recent_logs, acp_state, req).await;
        }
        WsClientAction::SessionList { request_id } => {
            let Some(proc) = agy_proc else {
                hub.publish_rpc_result(
                    request_id,
                    "session_list".to_string(),
                    false,
                    serde_json::json!({ "error": "agy acp process is not running" }),
                );
                return;
            };
            if !acp_state.initialized {
                acp_state.pending_list_requests.push(request_id);
                if !acp_state.init_in_flight {
                    let _ = send_initialize(proc, acp_state, recent_logs).await;
                }
                return;
            }
            send_session_list(proc, hub, recent_logs, acp_state, request_id).await;
        }
        WsClientAction::SessionLoad {
            request_id,
            session_id,
            work_dir,
        } => {
            let Some(proc) = agy_proc else {
                hub.publish_rpc_result(
                    request_id,
                    "session_load".to_string(),
                    false,
                    serde_json::json!({ "error": "agy acp process is not running" }),
                );
                return;
            };
            let effective_cwd = work_dir
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(ToOwned::to_owned)
                .unwrap_or_else(|| cfg.work_dir.to_string_lossy().into_owned());
            if !acp_state.initialized {
                acp_state
                    .pending_load_requests
                    .push((request_id, session_id, effective_cwd));
                if !acp_state.init_in_flight {
                    let _ = send_initialize(proc, acp_state, recent_logs).await;
                }
                return;
            }
            send_session_load(
                proc,
                hub,
                recent_logs,
                acp_state,
                request_id,
                session_id,
                effective_cwd,
            )
            .await;
        }
        WsClientAction::SessionSetConfig {
            request_id,
            session_id,
            config_id,
            value,
        } => {
            let Some(proc) = agy_proc else {
                hub.publish_rpc_result(
                    request_id,
                    "session_set_config".to_string(),
                    false,
                    serde_json::json!({ "error": "agy acp process is not running" }),
                );
                return;
            };
            let target_sid = session_id
                .filter(|s| !s.trim().is_empty())
                .or_else(|| acp_state.active_session_id.clone());
            let Some(sid) = target_sid else {
                hub.publish_rpc_result(
                    request_id,
                    "session_set_config".to_string(),
                    false,
                    serde_json::json!({ "error": "no active session to configure" }),
                );
                return;
            };
            let rpc_id = acp_state.alloc_id();
            let line = build_session_set_config_json(rpc_id, &sid, &config_id, &value);
            if let Err(err) = proc.send_json_line(&line).await {
                hub.publish_rpc_result(
                    request_id,
                    "session_set_config".to_string(),
                    false,
                    serde_json::json!({ "error": format!("failed to send session/set_config_option: {err}") }),
                );
            } else {
                recent_logs.push(format!(
                    "ACP session/set_config_option sent (session_id={sid}, {config_id}={value})"
                ));
                hub.publish_rpc_result(
                    request_id,
                    "session_set_config".to_string(),
                    true,
                    serde_json::json!({ "session_id": sid, "config_id": config_id, "value": value }),
                );
            }
        }
        WsClientAction::AccountUsage {
            request_id,
            force_refresh,
        } => {
            let cfg_clone = cfg.clone();
            let hub_clone = Arc::clone(hub);
            let logs_clone = Arc::clone(recent_logs);
            let cache_clone = Arc::clone(quota_cache);
            tokio::spawn(async move {
                let res = cache_clone.query(&cfg_clone, force_refresh).await;
                logs_clone.push(format!(
                    "account_usage ok={} force_refresh={} cached={} debounced={} supported={}",
                    res.ok,
                    force_refresh,
                    res.payload
                        .get("cached")
                        .and_then(Value::as_bool)
                        .unwrap_or(false),
                    res.payload
                        .get("debounced")
                        .and_then(Value::as_bool)
                        .unwrap_or(false),
                    res.payload
                        .get("supported")
                        .and_then(Value::as_bool)
                        .unwrap_or(true),
                ));
                hub_clone.publish_rpc_result(
                    request_id,
                    "account_usage".to_string(),
                    res.ok,
                    res.payload,
                );
            });
        }
        WsClientAction::SessionUsage {
            request_id,
            session_id,
        } => {
            let target_sid = session_id
                .filter(|s| !s.trim().is_empty())
                .or_else(|| acp_state.active_session_id.clone())
                .or_else(|| hub.active_turn().session_id);
            let Some(sid) = target_sid else {
                hub.publish_rpc_result(
                    request_id,
                    "session_usage".to_string(),
                    false,
                    serde_json::json!({ "error": "no active session" }),
                );
                return;
            };
            let home_dir = cfg.home_dir.clone();
            let store = Arc::clone(usage_store);
            let hub_clone = Arc::clone(hub);
            let live_ctx = acp_state.latest_context_windows.get(&sid).cloned();
            let live_turn = (acp_state.live_turn_session_id.as_deref() == Some(sid.as_str())
                && !acp_state.live_turn_usage.is_empty())
            .then(|| acp_state.live_turn_usage.clone());
            let sid_for_fallback = sid.clone();
            tokio::spawn(async move {
                let reconciled = tokio::task::spawn_blocking(move || {
                    store.get_session_usage(&home_dir, &sid).map(|s| (sid, s))
                })
                .await
                .ok()
                .flatten();

                if let Some((sid, snap)) = reconciled {
                    let merged_ctx = snap.merge_context_window(live_ctx);
                    let merged_turn = merge_turn_usage(snap.turn_usage.clone(), live_turn);
                    hub_clone.publish_usage_update_full(
                        Some(sid.clone()),
                        None,
                        "transcript_reconciled",
                        merged_ctx.clone(),
                        merged_turn.clone(),
                        Some(snap.session_usage.clone()),
                    );
                    hub_clone.publish_rpc_result(
                        request_id,
                        "session_usage".to_string(),
                        true,
                        serde_json::json!({
                            "session_id": sid,
                            "context_window": merged_ctx,
                            "turn_usage": merged_turn,
                            "session_usage": snap.session_usage,
                            "transcript_path": snap.transcript_path,
                        }),
                    );
                } else {
                    hub_clone.publish_rpc_result(
                        request_id,
                        "session_usage".to_string(),
                        true,
                        serde_json::json!({
                            "session_id": sid_for_fallback,
                            "context_window": live_ctx,
                            "turn_usage": live_turn,
                            "session_usage": Value::Null,
                        }),
                    );
                }
            });
        }
        WsClientAction::SetPolicyMode { mode, session_id } => {
            policy.set_default_mode(mode);
            if let Some(sid) = session_id.as_deref().filter(|s| !s.trim().is_empty()) {
                policy.set_session_mode(sid.to_string(), mode);
            } else {
                if let Some(active_sid) = acp_state.active_session_id.as_deref() {
                    policy.set_session_mode(active_sid.to_string(), mode);
                }
                if let Some(turn_sid) = hub.active_turn().session_id {
                    policy.set_session_mode(turn_sid, mode);
                }
            }
            recent_logs.push(format!(
                "updated approval policy mode to {mode:?} (session_id={session_id:?})"
            ));
        }
        WsClientAction::WorkspaceList {
            request_id,
            work_dir,
            touched_paths,
        } => {
            let effective_dir = work_dir
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(std::path::PathBuf::from)
                .unwrap_or_else(|| cfg.work_dir.clone());
            let hub_clone = Arc::clone(hub);
            tokio::spawn(async move {
                let dir_str = effective_dir.to_string_lossy().into_owned();
                match tokio::task::spawn_blocking(move || {
                    list_host_workspace_artifacts(&effective_dir, &touched_paths)
                })
                .await
                {
                    Ok(items) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_list".to_string(),
                        true,
                        serde_json::json!({"work_dir": dir_str, "artifacts": items}),
                    ),
                    Err(err) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_list".to_string(),
                        false,
                        serde_json::json!({"error": format!("workspace list failed: {err}")}),
                    ),
                }
            });
        }
        WsClientAction::WorkspaceRead {
            request_id,
            path,
            work_dir,
        } => {
            let hub_clone = Arc::clone(hub);
            let base_dir = work_dir
                .as_deref()
                .map(normalize_host_cwd)
                .filter(|s| !s.is_empty())
                .map(std::path::PathBuf::from)
                .unwrap_or_else(|| cfg.work_dir.clone());
            tokio::spawn(async move {
                match tokio::task::spawn_blocking(move || {
                    read_host_workspace_artifact(&base_dir, &path)
                })
                .await
                {
                    Ok(Ok(payload)) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_read".to_string(),
                        true,
                        payload,
                    ),
                    Ok(Err(msg)) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_read".to_string(),
                        false,
                        serde_json::json!({"error": msg}),
                    ),
                    Err(err) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_read".to_string(),
                        false,
                        serde_json::json!({"error": format!("workspace read failed: {err}")}),
                    ),
                }
            });
        }
        WsClientAction::WorkspaceDirs { request_id, path } => {
            let hub_clone = Arc::clone(hub);
            tokio::spawn(async move {
                match tokio::task::spawn_blocking(move || list_host_child_dirs(path.as_deref()))
                    .await
                {
                    Ok(Ok(payload)) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_dirs".to_string(),
                        true,
                        payload,
                    ),
                    Ok(Err(msg)) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_dirs".to_string(),
                        false,
                        serde_json::json!({"error": msg}),
                    ),
                    Err(err) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_dirs".to_string(),
                        false,
                        serde_json::json!({"error": format!("workspace dirs failed: {err}")}),
                    ),
                }
            });
        }
        WsClientAction::WorkspaceMkdir {
            request_id,
            parent_path,
            folder_name,
        } => {
            let hub_clone = Arc::clone(hub);
            tokio::spawn(async move {
                match tokio::task::spawn_blocking(move || {
                    create_host_subdir(&parent_path, &folder_name)
                })
                .await
                {
                    Ok(Ok(new_path)) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_mkdir".to_string(),
                        true,
                        serde_json::json!({"path": new_path}),
                    ),
                    Ok(Err(msg)) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_mkdir".to_string(),
                        false,
                        serde_json::json!({"error": msg}),
                    ),
                    Err(err) => hub_clone.publish_rpc_result(
                        request_id,
                        "workspace_mkdir".to_string(),
                        false,
                        serde_json::json!({"error": format!("workspace mkdir failed: {err}")}),
                    ),
                }
            });
        }
        WsClientAction::TokenHeatmap {
            request_id,
            range_days,
            tz_offset_minutes,
        } => {
            let hub_clone = Arc::clone(hub);
            let home_dir = cfg.home_dir.clone();
            tokio::spawn(async move {
                match tokio::task::spawn_blocking(move || {
                    crate::usage::scan_token_heatmap(&home_dir, range_days, tz_offset_minutes)
                })
                .await
                {
                    Ok(payload) => {
                        let val =
                            serde_json::to_value(payload).unwrap_or_else(|_| serde_json::json!({}));
                        hub_clone.publish_rpc_result(
                            request_id,
                            "token_heatmap".to_string(),
                            true,
                            val,
                        )
                    }
                    Err(err) => hub_clone.publish_rpc_result(
                        request_id,
                        "token_heatmap".to_string(),
                        false,
                        serde_json::json!({"error": format!("token heatmap failed: {err}")}),
                    ),
                };
            });
        }
    }
}

#[allow(clippy::too_many_arguments)]
async fn handle_agy_event(
    ev: AgyEvent,
    cfg: &ServeConfig,
    policy: &Arc<PolicyEngine>,
    hub: &Arc<AppWsHub>,
    recent_logs: &Arc<RecentLogBuffer>,
    usage_store: &Arc<TranscriptUsageStore>,
    agy_proc: Option<&Arc<AgyProcess>>,
    acp_state: &mut AcpSessionState,
) {
    match ev {
        AgyEvent::Frame { raw_line, frame } => {
            let passthrough: Value = serde_json::from_slice(&raw_line).unwrap_or(Value::Null);
            let current = hub.active_turn();

            match frame.classify() {
                Ok(RpcDispatch::ServerRequest { id, method, params }) => {
                    hub.publish_acp_frame(
                        current.session_id.clone(),
                        current.turn_id.clone(),
                        passthrough,
                    );

                    if method == "session/request_permission" {
                        let parsed = parse_permission_request_params(params.as_deref());
                        let assessment = policy.assess(&parsed.action);
                        let effective_mode =
                            policy.session_mode(parsed.action.session_id.as_deref());
                        let needs_user = assessment.requires_approval || parsed.is_question;
                        recent_logs.push(format!(
                            "permission request tool={} mode={effective_mode:?} is_question={} requires_approval={} needs_user={} allow_opt={:?}",
                            parsed.action.tool_name,
                            parsed.is_question,
                            assessment.requires_approval,
                            needs_user,
                            parsed.allow_option_id
                        ));
                        let policy = Arc::clone(policy);
                        let hub = Arc::clone(hub);
                        let agy_opt = agy_proc.cloned();

                        tokio::spawn(async move {
                            let (approved, outcome_label, chosen_option_id) = if needs_user {
                                let prev = hub.active_turn();
                                hub.update_active_turn(ActiveTurnStatus {
                                    state: TurnState::AwaitingApproval,
                                    session_id: parsed
                                        .action
                                        .session_id
                                        .clone()
                                        .or(prev.session_id.clone()),
                                    turn_id: parsed.action.turn_id.clone().or(prev.turn_id.clone()),
                                    active_tool: Some(parsed.action.tool_name.clone()),
                                    ..prev.clone()
                                });

                                let (payload, resolution) = policy
                                    .request_approval_with_options(
                                        &parsed.action,
                                        &assessment,
                                        parsed.options.clone(),
                                        parsed.is_question,
                                        None,
                                        |approval| {
                                            hub.publish_approval_request(approval.clone());
                                        },
                                    )
                                    .await;

                                hub.publish_approval_resolved(
                                    payload.approval_id,
                                    resolution.outcome.clone(),
                                );
                                hub.update_active_turn(prev);
                                let is_allowed = resolution.outcome.is_allowed();
                                let label = resolution
                                    .reason
                                    .clone()
                                    .unwrap_or_else(|| format!("{:?}", resolution.outcome));
                                let opt_id = resolution.selected_option_id.or_else(|| {
                                    if is_allowed {
                                        parsed.allow_option_id.clone()
                                    } else {
                                        None
                                    }
                                });
                                (is_allowed, label, opt_id)
                            } else {
                                (
                                    true,
                                    "policy_auto_allowed".to_string(),
                                    parsed.allow_option_id.clone(),
                                )
                            };

                            if let Some(proc) = agy_opt {
                                let resp_line = build_permission_response_json(
                                    &id,
                                    approved,
                                    &outcome_label,
                                    chosen_option_id.as_deref(),
                                );
                                if let Err(err) = proc.send_json_line(&resp_line).await {
                                    tracing::error!(error = %err, "failed writing permission response to agy stdin");
                                }
                            }
                        });
                    }
                }
                Ok(RpcDispatch::Notification { method, params }) => {
                    let parsed_params = params
                        .as_deref()
                        .and_then(|raw| serde_json::from_str::<Value>(raw.get()).ok());
                    if method == "session/update"
                        && let Some(ref val) = parsed_params
                    {
                        if let Some(update) = val.get("update")
                            && update.get("sessionUpdate").and_then(Value::as_str)
                                == Some("usage_update")
                        {
                            let sid = val
                                .get("sessionId")
                                .and_then(Value::as_str)
                                .map(ToOwned::to_owned)
                                .or_else(|| current.session_id.clone())
                                .or_else(|| acp_state.active_session_id.clone());
                            let ctx = extract_context_window_from_value(update);
                            if let (Some(s), Some(c)) = (&sid, &ctx) {
                                acp_state
                                    .latest_context_windows
                                    .insert(s.clone(), c.clone());
                            }
                            if let Some(turn_meta) = extract_turn_usage_from_acp_meta(update) {
                                if sid.is_some() && acp_state.live_turn_session_id != sid {
                                    acp_state.live_turn_session_id = sid.clone();
                                    acp_state.live_turn_usage = TurnUsage::default();
                                }
                                let prev_steps = acp_state.live_turn_usage.step_count.unwrap_or(0);
                                acp_state.live_turn_usage = TurnUsage {
                                    turn_index: acp_state.live_turn_usage.turn_index,
                                    model: turn_meta
                                        .model
                                        .or_else(|| acp_state.live_turn_usage.model.clone()),
                                    uncached_input_tokens: turn_meta.uncached_input_tokens,
                                    cache_read_tokens: turn_meta.cache_read_tokens,
                                    cache_write_tokens: turn_meta.cache_write_tokens,
                                    output_tokens: turn_meta.output_tokens,
                                    thinking_tokens: turn_meta.thinking_tokens,
                                    step_count: Some(prev_steps.saturating_add(1)),
                                };
                            } else if let Some(step) = extract_step_usage_from_value(update) {
                                if sid.is_some() && acp_state.live_turn_session_id != sid {
                                    acp_state.live_turn_session_id = sid.clone();
                                    acp_state.live_turn_usage = TurnUsage::default();
                                }
                                acp_state.live_turn_usage.add_step(&step);
                            }
                            let turn_usage_opt = (acp_state.live_turn_session_id == sid
                                && !acp_state.live_turn_usage.is_empty())
                            .then(|| acp_state.live_turn_usage.clone());
                            if ctx.is_some() || turn_usage_opt.is_some() {
                                hub.publish_usage_update_full(
                                    sid,
                                    current.turn_id.clone(),
                                    "acp_live",
                                    ctx,
                                    turn_usage_opt,
                                    None,
                                );
                            }
                        }
                        // Only bump step_count when a real prompt turn is already active;
                        // never promote idle sessions to Running on metadata updates like
                        // available_commands_update / config_option_update / usage_update.
                        if current.has_active_turn() && acp_state.loading_session_id.is_none() {
                            let update_kind = val
                                .get("update")
                                .and_then(|u| u.get("sessionUpdate"))
                                .and_then(Value::as_str);
                            if matches!(
                                update_kind,
                                Some("agent_message_chunk")
                                    | Some("agent_thought_chunk")
                                    | Some("tool_call")
                                    | Some("tool_call_update")
                            ) {
                                hub.update_active_turn(ActiveTurnStatus {
                                    step_count: Some(current.step_count.unwrap_or(0) + 1),
                                    ..current.clone()
                                });
                            }
                        }
                    }
                    hub.publish_acp_frame(
                        current
                            .session_id
                            .or_else(|| acp_state.active_session_id.clone()),
                        current.turn_id,
                        passthrough,
                    );
                }
                Ok(RpcDispatch::Response { id, result, error }) => {
                    let parsed_result = result
                        .as_deref()
                        .and_then(|raw| serde_json::from_str::<Value>(raw.get()).ok());

                    if let Some(ref val) = parsed_result
                        && let Some(ver) = val
                            .get("agentInfo")
                            .and_then(|ai| ai.get("version"))
                            .and_then(Value::as_str)
                    {
                        hub.set_agy_version(Some(ver.to_string()));
                    }

                    hub.publish_acp_frame(
                        current
                            .session_id
                            .clone()
                            .or_else(|| acp_state.active_session_id.clone()),
                        current.turn_id.clone(),
                        passthrough,
                    );

                    if let Ok(rpc_id) = id.get().trim().parse::<u64>()
                        && let Some(pending) = acp_state.pending_rpcs.remove(&rpc_id)
                    {
                        match pending {
                            PendingRpcKind::Initialize => {
                                acp_state.init_in_flight = false;
                                if error.is_some() {
                                    let msg = extract_rpc_error_message(error.as_deref());
                                    recent_logs.push(format!("ACP initialize error: {msg}"));
                                    acp_state.pending_after_init = None;
                                    hub.update_active_turn(ActiveTurnStatus::default());
                                    hub.publish_error_event("acp_initialize_failed", &msg, true);
                                } else {
                                    acp_state.initialized = true;
                                    recent_logs.push("ACP initialize succeeded".to_string());
                                    if let Some(proc) = agy_proc {
                                        let queued_lists: Vec<String> =
                                            std::mem::take(&mut acp_state.pending_list_requests);
                                        for req_id in queued_lists {
                                            send_session_list(
                                                proc,
                                                hub,
                                                recent_logs,
                                                acp_state,
                                                req_id,
                                            )
                                            .await;
                                        }
                                        let queued_loads: Vec<(String, String, String)> =
                                            std::mem::take(&mut acp_state.pending_load_requests);
                                        for (req_id, sid, cwd) in queued_loads {
                                            send_session_load(
                                                proc,
                                                hub,
                                                recent_logs,
                                                acp_state,
                                                req_id,
                                                sid,
                                                cwd,
                                            )
                                            .await;
                                        }
                                    }
                                    if let Some(req) = acp_state.pending_after_init.take() {
                                        if let Some(proc) = agy_proc {
                                            dispatch_prompt_after_init(
                                                proc,
                                                hub,
                                                recent_logs,
                                                acp_state,
                                                req,
                                            )
                                            .await;
                                        } else {
                                            hub.update_active_turn(ActiveTurnStatus::default());
                                        }
                                    }
                                }
                            }
                            PendingRpcKind::SessionNew {
                                pending_prompt_text,
                                desired_model,
                                desired_thought_level,
                            } => {
                                if error.is_some() {
                                    let msg = extract_rpc_error_message(error.as_deref());
                                    recent_logs.push(format!("ACP session/new error: {msg}"));
                                    hub.update_active_turn(ActiveTurnStatus::default());
                                    hub.publish_error_event("acp_session_new_failed", &msg, true);
                                } else if let Some(sid) = parsed_result
                                    .as_ref()
                                    .and_then(|v| v.get("sessionId"))
                                    .and_then(Value::as_str)
                                    .map(ToOwned::to_owned)
                                {
                                    acp_state.active_session_id = Some(sid.clone());
                                    acp_state.known_session_ids.insert(sid.clone());
                                    recent_logs.push(format!("ACP session/new ready: {sid}"));
                                    if let Some(proc) = agy_proc {
                                        let mut configs = Vec::new();
                                        let cur_model = extract_current_config_value(
                                            parsed_result.as_ref(),
                                            "model",
                                        );
                                        if let Some(m) = desired_model
                                            && cur_model.as_deref() != Some(m.as_str())
                                        {
                                            configs.push(("model".to_string(), m));
                                        }
                                        let cur_thought = extract_current_config_value(
                                            parsed_result.as_ref(),
                                            "thought_level",
                                        );
                                        if let Some(t) = desired_thought_level
                                            && cur_thought.as_deref() != Some(t.as_str())
                                        {
                                            configs.push(("thought_level".to_string(), t));
                                        }
                                        apply_pre_prompt_configs_or_send(
                                            proc,
                                            hub,
                                            recent_logs,
                                            acp_state,
                                            sid,
                                            configs,
                                            pending_prompt_text,
                                        )
                                        .await;
                                    } else {
                                        hub.update_active_turn(ActiveTurnStatus::default());
                                    }
                                } else {
                                    hub.update_active_turn(ActiveTurnStatus::default());
                                    hub.publish_error_event(
                                        "acp_session_new_missing_id",
                                        "agy session/new response did not contain sessionId",
                                        true,
                                    );
                                }
                            }
                            PendingRpcKind::SessionPrePromptConfig {
                                session_id,
                                remaining_configs,
                                pending_prompt_text,
                            } => {
                                if error.is_some() {
                                    let msg = extract_rpc_error_message(error.as_deref());
                                    recent_logs.push(format!(
                                        "ACP pre-prompt set_config error (continuing to prompt): {msg}"
                                    ));
                                }
                                if let Some(proc) = agy_proc {
                                    apply_pre_prompt_configs_or_send(
                                        proc,
                                        hub,
                                        recent_logs,
                                        acp_state,
                                        session_id,
                                        remaining_configs,
                                        pending_prompt_text,
                                    )
                                    .await;
                                } else {
                                    hub.update_active_turn(ActiveTurnStatus::default());
                                }
                            }
                            PendingRpcKind::SessionPrompt { session_id } => {
                                if error.is_some() {
                                    let msg = extract_rpc_error_message(error.as_deref());
                                    recent_logs.push(format!("ACP session/prompt error: {msg}"));
                                    hub.publish_error_event("acp_prompt_failed", &msg, true);
                                } else {
                                    recent_logs.push(format!(
                                        "ACP session/prompt completed (session_id={session_id})"
                                    ));
                                }
                                // Reconcile cumulative turn_usage & session_usage from native transcript_full.jsonl.
                                {
                                    let home_dir = cfg.home_dir.clone();
                                    let store = Arc::clone(usage_store);
                                    let hub_clone = Arc::clone(hub);
                                    let sid_clone = session_id.clone();
                                    let live_ctx =
                                        acp_state.latest_context_windows.get(&session_id).cloned();
                                    let mut live_turn = (acp_state.live_turn_session_id.as_deref()
                                        == Some(session_id.as_str())
                                        && !acp_state.live_turn_usage.is_empty())
                                    .then(|| acp_state.live_turn_usage.clone());
                                    if let Some(ref val) = parsed_result
                                        && let Some(step) = extract_step_usage_from_value(val)
                                    {
                                        let mut result_turn = TurnUsage::default();
                                        result_turn.add_step(&step);
                                        if !result_turn.is_empty() {
                                            live_turn =
                                                merge_turn_usage(live_turn, Some(result_turn));
                                        }
                                    }
                                    tokio::spawn(async move {
                                        let mut reconciled = None;
                                        for attempt in 0..2 {
                                            if attempt > 0 {
                                                tokio::time::sleep(Duration::from_millis(250))
                                                    .await;
                                            }
                                            let hd = home_dir.clone();
                                            let sid_try = sid_clone.clone();
                                            let st = Arc::clone(&store);
                                            let snap = tokio::task::spawn_blocking(move || {
                                                st.get_session_usage(&hd, &sid_try)
                                            })
                                            .await
                                            .ok()
                                            .flatten();
                                            let has_turns = snap.as_ref().is_some_and(|s| {
                                                s.session_usage.turn_count.unwrap_or(0) > 0
                                            });
                                            reconciled = snap;
                                            if has_turns {
                                                break;
                                            }
                                        }
                                        if let Some(snap) = reconciled {
                                            let merged_ctx = snap.merge_context_window(live_ctx);
                                            let merged_turn = merge_turn_usage(
                                                snap.turn_usage.clone(),
                                                live_turn,
                                            );
                                            hub_clone.publish_usage_update_full(
                                                Some(snap.session_id),
                                                None,
                                                "transcript_reconciled",
                                                merged_ctx,
                                                merged_turn,
                                                Some(snap.session_usage),
                                            );
                                        } else if live_ctx.is_some() || live_turn.is_some() {
                                            hub_clone.publish_usage_update_full(
                                                Some(sid_clone),
                                                None,
                                                "acp_live",
                                                live_ctx,
                                                live_turn,
                                                None,
                                            );
                                        }
                                    });
                                }
                                hub.update_active_turn(ActiveTurnStatus {
                                    state: TurnState::Idle,
                                    session_id: Some(session_id),
                                    ..ActiveTurnStatus::default()
                                });
                            }
                            PendingRpcKind::SessionList { request_id } => {
                                if error.is_some() {
                                    let msg = extract_rpc_error_message(error.as_deref());
                                    recent_logs.push(format!("ACP session/list error: {msg}"));
                                    hub.publish_rpc_result(
                                        request_id,
                                        "session_list".to_string(),
                                        false,
                                        serde_json::json!({ "error": msg }),
                                    );
                                } else {
                                    let mut payload = parsed_result
                                        .unwrap_or_else(|| serde_json::json!({ "sessions": [] }));
                                    enrich_session_list_titles(&cfg.home_dir, &mut payload);
                                    hub.publish_rpc_result(
                                        request_id,
                                        "session_list".to_string(),
                                        true,
                                        payload,
                                    );
                                }
                            }
                            PendingRpcKind::SessionLoad {
                                request_id,
                                session_id,
                            } => {
                                acp_state.loading_session_id = None;
                                if error.is_some() {
                                    let msg = extract_rpc_error_message(error.as_deref());
                                    recent_logs.push(format!("ACP session/load error: {msg}"));
                                    hub.publish_rpc_result(
                                        request_id,
                                        "session_load".to_string(),
                                        false,
                                        serde_json::json!({ "session_id": session_id, "error": msg }),
                                    );
                                } else {
                                    acp_state.active_session_id = Some(session_id.clone());
                                    acp_state.known_session_ids.insert(session_id.clone());
                                    recent_logs
                                        .push(format!("ACP session/load ready: {session_id}"));
                                    // Reconcile historical session token totals from native transcript_full.jsonl.
                                    {
                                        let home_dir = cfg.home_dir.clone();
                                        let store = Arc::clone(usage_store);
                                        let hub_clone = Arc::clone(hub);
                                        let sid_clone = session_id.clone();
                                        let live_ctx = acp_state
                                            .latest_context_windows
                                            .get(&session_id)
                                            .cloned();
                                        tokio::spawn(async move {
                                            let reconciled =
                                                tokio::task::spawn_blocking(move || {
                                                    store.get_session_usage(&home_dir, &sid_clone)
                                                })
                                                .await
                                                .ok()
                                                .flatten();
                                            if let Some(snap) = reconciled {
                                                let merged_ctx =
                                                    snap.merge_context_window(live_ctx);
                                                hub_clone.publish_usage_update_full(
                                                    Some(snap.session_id),
                                                    None,
                                                    "transcript_reconciled",
                                                    merged_ctx,
                                                    snap.turn_usage,
                                                    Some(snap.session_usage),
                                                );
                                            }
                                        });
                                    }
                                    hub.publish_rpc_result(
                                        request_id,
                                        "session_load".to_string(),
                                        true,
                                        serde_json::json!({ "session_id": session_id }),
                                    );
                                }
                            }
                        }
                    }
                }
                Err(err) => {
                    tracing::warn!(error = %err, "unclassified ACP JSON-RPC frame ignored");
                }
            }
        }
        AgyEvent::OversizedFrame { discarded_bytes } => {
            recent_logs.push(format!(
                "oversized ACP frame dropped ({discarded_bytes} bytes)"
            ));
            hub.publish_error_event(
                "acp_frame_oversized",
                &format!("dropped ACP frame exceeding 16 MiB ({discarded_bytes} bytes)"),
                true,
            );
        }
        AgyEvent::InvalidJsonFrame { error } => {
            recent_logs.push(format!("malformed ACP frame: {error}"));
            hub.publish_error_event(
                "acp_invalid_json",
                &format!("malformed ACP frame: {error}"),
                true,
            );
        }
        AgyEvent::FastCrash(diag) => {
            acp_state.reset();
            recent_logs.push(diag.message.clone());
            let cancelled = policy.cancel_all();
            for id in cancelled {
                hub.publish_approval_resolved(id, ApprovalOutcome::Cancelled);
            }
            hub.update_active_turn(ActiveTurnStatus::default());
            hub.publish_error_event("agy_fast_crash_fatal", &diag.message, false);
        }
        AgyEvent::Exited { exit_code, signal } => {
            acp_state.reset();
            recent_logs.push(format!(
                "agy exited (exit_code={exit_code:?}, signal={signal:?})"
            ));
            let cancelled = policy.cancel_all();
            for id in cancelled {
                hub.publish_approval_resolved(id, ApprovalOutcome::Cancelled);
            }
            hub.update_active_turn(ActiveTurnStatus::default());
            hub.publish_error_event(
                "agy_exited",
                &format!("agy exited (exit_code={exit_code:?}, signal={signal:?})"),
                true,
            );
        }
    }
}

fn list_host_workspace_artifacts(
    work_dir: &std::path::Path,
    touched_paths: &[String],
) -> Vec<Value> {
    use std::collections::HashSet;
    use std::time::UNIX_EPOCH;
    const SKIP: &[&str] = &[
        ".git",
        ".gradle",
        ".idea",
        ".vscode",
        "target",
        "build",
        "node_modules",
        "__pycache__",
        ".venv",
        "venv",
        "dist",
        "out",
    ];
    let mut seen: HashSet<String> = HashSet::new();
    let mut out: Vec<(u64, String, Value)> = Vec::new();
    let mut push_file = |path: &std::path::Path| -> usize {
        let Ok(meta) = std::fs::metadata(path) else {
            return out.len();
        };
        if !meta.is_file() {
            return out.len();
        }
        let abs = path.to_string_lossy().into_owned();
        if !seen.insert(abs.to_ascii_lowercase()) {
            return out.len();
        }
        let mtime = meta
            .modified()
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_secs())
            .unwrap_or(0);
        let rel = path
            .strip_prefix(work_dir)
            .ok()
            .map(|p| p.to_string_lossy().replace('\\', "/"))
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| {
                path.file_name()
                    .map(|n| n.to_string_lossy().into_owned())
                    .unwrap_or_else(|| abs.clone())
            });
        out.push((mtime, rel.to_ascii_lowercase(), serde_json::json!({"name": rel, "path": abs, "size_bytes": meta.len(), "modified_sec": mtime, "is_directory": false})));
        out.len()
    };
    for raw in touched_paths {
        let cleaned = sanitize_host_artifact_path(raw);
        if cleaned.is_empty() {
            continue;
        }
        let p = std::path::PathBuf::from(&cleaned);
        if p.is_absolute() {
            push_file(&p);
        } else {
            push_file(&work_dir.join(&p));
        }
    }
    if work_dir.is_dir() {
        let mut stack = vec![(work_dir.to_path_buf(), 0usize)];
        while let Some((dir, depth)) = stack.pop() {
            let Ok(rd) = std::fs::read_dir(&dir) else {
                continue;
            };
            for e in rd.flatten() {
                let Ok(ft) = e.file_type() else {
                    continue;
                };
                if ft.is_symlink() {
                    continue;
                }
                let p = e.path();
                if ft.is_dir() && depth < 4 {
                    let n = e.file_name().to_string_lossy().into_owned();
                    if !SKIP.iter().any(|s| s.eq_ignore_ascii_case(&n)) {
                        stack.push((p, depth + 1));
                    }
                } else if ft.is_file() && push_file(&p) >= 600 {
                    stack.clear();
                    break;
                }
            }
        }
    }
    out.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
    out.truncate(200);
    out.into_iter().map(|(_, _, v)| v).collect()
}

fn sanitize_host_artifact_path(raw: &str) -> String {
    let mut s = raw.trim().to_string();
    if s.is_empty() {
        return s;
    }
    if (s.starts_with("file://") || s.starts_with("FILE://"))
        && let Some(decoded) = decode_workspace_uri_to_cwd(&s)
    {
        s = decoded;
    }
    if let Some(idx) = s.find('#') {
        s.truncate(idx);
    }
    // Strip trailing :line or :line:col (without touching Windows drive letter C:)
    loop {
        if let Some(colon) = s.rfind(':') {
            let tail = &s[colon + 1..];
            if colon > 1 && !tail.is_empty() && tail.chars().all(|c| c.is_ascii_digit()) {
                s.truncate(colon);
                continue;
            }
        }
        break;
    }
    #[cfg(windows)]
    {
        let b = s.as_bytes();
        if b.len() >= 3 && b[0] == b'/' && b[1].is_ascii_alphabetic() && b[2] == b':' {
            s.remove(0);
        }
        s = s.replace('/', "\\");
    }
    s.trim().to_string()
}

fn read_host_workspace_artifact(
    default_work_dir: &std::path::Path,
    raw_path: &str,
) -> Result<Value, String> {
    use base64::Engine as _;
    let t = sanitize_host_artifact_path(raw_path);
    if t.is_empty() {
        return Err("path is empty".to_string());
    }
    let p = std::path::PathBuf::from(&t);
    let path = if p.is_absolute() {
        p
    } else {
        default_work_dir.join(&p)
    };
    let meta =
        std::fs::metadata(&path).map_err(|e| format!("无法访问文件 {}: {e}", path.display()))?;
    if !meta.is_file() {
        return Err(format!("目标不是普通文件：{}", path.display()));
    }
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    let is_image = matches!(
        ext.as_str(),
        "png" | "jpg" | "jpeg" | "webp" | "gif" | "bmp" | "ico"
    );
    let size = meta.len();
    if is_image {
        if size > 8 * 1024 * 1024 {
            return Err("图片超过 8MB 预览限制".to_string());
        }
        let bytes = std::fs::read(&path).map_err(|e| format!("读取图片失败: {e}"))?;
        let b64 = base64::engine::general_purpose::STANDARD.encode(&bytes);
        Ok(
            serde_json::json!({"path": path.to_string_lossy(), "is_image": true, "image_base64": b64, "size_bytes": size, "truncated": false}),
        )
    } else {
        let bytes = std::fs::read(&path).map_err(|e| format!("读取文件失败: {e}"))?;
        let trunc = bytes.len() > 512 * 1024;
        let slice = if trunc {
            &bytes[..512 * 1024]
        } else {
            &bytes[..]
        };
        let mut text = String::from_utf8_lossy(slice).into_owned();
        if trunc {
            text.push_str("\n\n…（文件超过 512KB，已截断显示）");
        }
        Ok(
            serde_json::json!({"path": path.to_string_lossy(), "is_image": false, "content": text, "size_bytes": size, "truncated": trunc}),
        )
    }
}

fn normalize_host_cwd(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    #[cfg(windows)]
    {
        let mut norm = trimmed.replace('/', "\\");
        let b = norm.as_bytes();
        if b.len() >= 2 && b[0].is_ascii_alphabetic() && b[1] == b':' {
            let up = (b[0] as char).to_ascii_uppercase();
            norm.replace_range(0..1, &up.to_string());
            if norm.len() == 2 {
                norm.push(std::path::MAIN_SEPARATOR);
            } else {
                while norm.len() > 3 && norm.ends_with(std::path::MAIN_SEPARATOR) {
                    norm.pop();
                }
            }
        } else {
            while norm.len() > 1 && norm.ends_with(std::path::MAIN_SEPARATOR) {
                norm.pop();
            }
        }
        norm
    }
    #[cfg(not(windows))]
    {
        let mut norm = trimmed.to_string();
        while norm.len() > 1 && norm.ends_with('/') {
            norm.pop();
        }
        norm
    }
}

fn decode_workspace_uri_to_cwd(raw_uris: &str) -> Option<String> {
    let t = raw_uris.trim();
    if t.is_empty() {
        return None;
    }
    let first = if t.starts_with('[') {
        serde_json::from_str::<Vec<String>>(t)
            .ok()?
            .into_iter()
            .find(|u| !u.trim().is_empty())?
    } else {
        t.to_string()
    };
    let mut s = first.trim().to_string();
    if let Some(r) = s.strip_prefix("file:///") {
        s = r.to_string();
    } else if let Some(r) = s.strip_prefix("file://") {
        s = r.to_string();
    }
    let mut out = Vec::with_capacity(s.len());
    let raw = s.as_bytes();
    let mut i = 0;
    while i < raw.len() {
        if raw[i] == b'%'
            && i + 2 < raw.len()
            && let (Some(h), Some(l)) = (
                (raw[i + 1] as char).to_digit(16),
                (raw[i + 2] as char).to_digit(16),
            )
        {
            out.push(((h << 4) | l) as u8);
            i += 3;
            continue;
        }
        out.push(raw[i]);
        i += 1;
    }
    let norm = normalize_host_cwd(&String::from_utf8(out).unwrap_or(s));
    if norm.is_empty() { None } else { Some(norm) }
}

fn list_host_child_dirs(raw_path: Option<&str>) -> Result<Value, String> {
    let t = raw_path.unwrap_or("").trim();
    #[cfg(windows)]
    if t.is_empty() || t == "/" || t == "\\" {
        let mut entries = Vec::new();
        for c in b'A'..=b'Z' {
            let root = format!("{}:\\", c as char);
            if std::path::Path::new(&root).is_dir() {
                entries.push(serde_json::json!({ "name": root, "path": root }));
            }
        }
        return Ok(
            serde_json::json!({ "current_path": "", "parent_path": Value::Null, "entries": entries }),
        );
    }
    let dir_str = if t.is_empty() {
        "/".to_string()
    } else {
        normalize_host_cwd(t)
    };
    let dir_path = std::path::PathBuf::from(&dir_str);
    if !dir_path.is_dir() {
        return Err(format!("目录不存在：{dir_str}"));
    }
    let mut entries = Vec::new();
    for entry in std::fs::read_dir(&dir_path)
        .map_err(|e| format!("无法读取目录：{e}"))?
        .flatten()
    {
        if !entry.file_type().map(|ft| ft.is_dir()).unwrap_or(false) {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        if name.starts_with('$') || name.eq_ignore_ascii_case("System Volume Information") {
            continue;
        }
        entries.push((name, normalize_host_cwd(&entry.path().to_string_lossy())));
    }
    entries.sort_by_key(|a| a.0.to_lowercase());
    entries.truncate(300);
    let parent_path = match dir_path.parent() {
        Some(p) if !p.as_os_str().is_empty() => {
            let ps = normalize_host_cwd(&p.to_string_lossy());
            Value::String(if ps == dir_str { String::new() } else { ps })
        }
        _ => {
            if cfg!(windows) {
                Value::String(String::new())
            } else {
                Value::Null
            }
        }
    };
    let json_entries: Vec<Value> = entries
        .into_iter()
        .map(|(n, p)| serde_json::json!({"name": n, "path": p}))
        .collect();
    Ok(
        serde_json::json!({ "current_path": dir_str, "parent_path": parent_path, "entries": json_entries }),
    )
}

fn create_host_subdir(parent_path: &str, folder_name: &str) -> Result<String, String> {
    let parent = normalize_host_cwd(parent_path);
    let name = folder_name.trim();
    if parent.is_empty() {
        return Err("请先进入具体目录后再新建文件夹".to_string());
    }
    if name.is_empty()
        || name.contains('/')
        || name.contains(std::path::MAIN_SEPARATOR)
        || name == "."
        || name == ".."
    {
        return Err("文件夹名称不合法".to_string());
    }
    let target = std::path::Path::new(&parent).join(name);
    std::fs::create_dir_all(&target).map_err(|e| format!("新建文件夹失败：{e}"))?;
    Ok(normalize_host_cwd(&target.to_string_lossy()))
}

#[cfg(windows)]
fn enrich_session_list_titles(home_dir: &std::path::Path, payload: &mut Value) {
    let Some(sessions) = payload.get_mut("sessions").and_then(Value::as_array_mut) else {
        return;
    };
    if sessions.is_empty() {
        return;
    }

    let mut meta: std::collections::HashMap<String, (String, String, Option<String>)> =
        std::collections::HashMap::new();
    let db_candidates = [
        home_dir
            .join(".gemini")
            .join("antigravity-cli")
            .join("conversation_summaries.db"),
        home_dir
            .join(".gemini")
            .join("antigravity")
            .join("conversation_summaries.db"),
    ];
    let flags =
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY | rusqlite::OpenFlags::SQLITE_OPEN_NO_MUTEX;
    for db_path in &db_candidates {
        if !db_path.exists() {
            continue;
        }
        let Ok(conn) = rusqlite::Connection::open_with_flags(db_path, flags) else {
            continue;
        };
        let Ok(mut stmt) = conn.prepare(
            "SELECT conversation_id, COALESCE(title, ''), COALESCE(preview, ''), COALESCE(workspace_uris, '') FROM conversation_summaries",
        ) else { continue; };
        let Ok(rows) = stmt.query_map([], |row| {
            Ok((
                row.get::<_, String>(0)?,
                row.get::<_, String>(1)?,
                row.get::<_, String>(2)?,
                row.get::<_, String>(3)?,
            ))
        }) else {
            continue;
        };
        for (cid, title, preview, uris) in rows.flatten() {
            let e = meta
                .entry(cid)
                .or_insert_with(|| (String::new(), String::new(), None));
            if e.0.is_empty() && !title.trim().is_empty() {
                e.0 = title.trim().to_string();
            }
            if e.1.is_empty() && !preview.trim().is_empty() {
                e.1 = preview.trim().to_string();
            }
            if e.2.is_none() {
                e.2 = decode_workspace_uri_to_cwd(&uris);
            }
        }
    }

    for item in sessions.iter_mut() {
        let Some(obj) = item.as_object_mut() else {
            continue;
        };
        let sid = obj
            .get("sessionId")
            .or_else(|| obj.get("session_id"))
            .and_then(Value::as_str)
            .unwrap_or_default()
            .to_string();
        if let Some((db_title, db_preview, db_cwd)) = meta.get(&sid) {
            let cur_title = obj
                .get("title")
                .and_then(Value::as_str)
                .unwrap_or_default()
                .trim();
            let is_placeholder = cur_title.is_empty() || cur_title.starts_with("Conversation ");
            if !db_title.is_empty() {
                obj.insert("title".to_string(), Value::String(db_title.clone()));
            } else if is_placeholder && !db_preview.is_empty() {
                obj.insert("title".to_string(), Value::String(db_preview.clone()));
            }
            if let Some(cwd) = db_cwd {
                obj.insert("cwd".to_string(), Value::String(cwd.clone()));
            } else if let Some(existing) = obj.get("cwd").and_then(Value::as_str) {
                obj.insert(
                    "cwd".to_string(),
                    Value::String(normalize_host_cwd(existing)),
                );
            }
        } else if let Some(existing) = obj.get("cwd").and_then(Value::as_str) {
            obj.insert(
                "cwd".to_string(),
                Value::String(normalize_host_cwd(existing)),
            );
        }
    }
}

#[cfg(not(windows))]
fn enrich_session_list_titles(_home_dir: &std::path::Path, _payload: &mut Value) {}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::executor::{InputActionParams, StubExecutor};
    use crate::ipc::app_ws::bind_loopback_ws;
    use crate::ipc::app_ws::{ClientMessage, serve_app_ws};
    use futures_util::{SinkExt, StreamExt};
    use tokio_tungstenite::tungstenite::Message;
    use tokio_tungstenite::tungstenite::client::IntoClientRequest;

    #[test]
    fn parse_permission_request_tolerates_raw_input_and_extracts_dangerous_argv() {
        let raw = RawValue::from_string(
            serde_json::json!({
                "sessionId": "sess-99",
                "turnId": "turn-7",
                "toolCall": {
                    "title": "Run shell command",
                    "rawInput": {
                        "program": "pm",
                        "args": ["uninstall", "com.example.demo"]
                    }
                },
                "options": [
                    { "optionId": "opt-allow-1", "kind": "allow_once" },
                    { "optionId": "opt-deny-1", "kind": "reject_once" }
                ]
            })
            .to_string(),
        )
        .unwrap();

        let parsed = parse_permission_request_params(Some(&raw));
        assert_eq!(parsed.action.session_id.as_deref(), Some("sess-99"));
        assert_eq!(parsed.action.turn_id.as_deref(), Some("turn-7"));
        assert_eq!(parsed.allow_option_id.as_deref(), Some("opt-allow-1"));
        assert_eq!(
            parsed.action.argv,
            Some(vec![
                "pm".to_string(),
                "uninstall".to_string(),
                "com.example.demo".to_string()
            ])
        );

        let engine = PolicyEngine::new(Duration::from_secs(5));
        let assessment = engine.assess(&parsed.action);
        assert!(!parsed.is_question);
        assert!(assessment.requires_approval);
        assert!(assessment.requires_explicit_confirm);

        // FullSu must auto-approve without false-positive is_question classification.
        engine.set_session_mode("sess-99", crate::policy::SessionPolicyMode::FullSu);
        let full_su_assessment = engine.assess(&parsed.action);
        assert!(!full_su_assessment.requires_approval);
    }

    #[test]
    fn full_su_does_not_misclassify_tool_permissions_as_questions_but_keeps_real_questions() {
        // 1. Shell/execute permission with non-standard option IDs ("proceed"/"cancel")
        let cmd_raw = RawValue::from_string(
            serde_json::json!({
                "sessionId": "sess-su",
                "toolCall": {
                    "title": "Run command",
                    "kind": "execute",
                    "rawInput": { "CommandLine": "id" }
                },
                "options": [
                    { "optionId": "proceed", "label": "继续执行" },
                    { "optionId": "cancel", "label": "取消" }
                ]
            })
            .to_string(),
        )
        .unwrap();
        let cmd_parsed = parse_permission_request_params(Some(&cmd_raw));
        assert!(!cmd_parsed.is_question);
        assert_eq!(cmd_parsed.allow_option_id.as_deref(), Some("proceed"));

        // 2. Genuine ask_question prompt must still trigger is_question = true even in FullSu
        let q_raw = RawValue::from_string(
            serde_json::json!({
                "sessionId": "sess-su",
                "toolCall": {
                    "title": "ask_question",
                    "rawInput": { "question": "Which theme do you prefer?" }
                },
                "options": [
                    { "optionId": "dark", "label": "Dark" },
                    { "optionId": "light", "label": "Light" }
                ]
            })
            .to_string(),
        )
        .unwrap();
        let q_parsed = parse_permission_request_params(Some(&q_raw));
        assert!(q_parsed.is_question);
    }

    #[tokio::test]
    async fn stub_executor_cancels_active_task_on_emergency_stop() {
        let exec = Arc::new(StubExecutor::with_delay_ms(5_000));
        let exec_run = Arc::clone(&exec);
        let handle = tokio::spawn(async move {
            exec_run
                .input_action(InputActionParams::Tap { x: 10, y: 20 })
                .await
        });

        tokio::time::sleep(Duration::from_millis(30)).await;
        let cancelled = exec.cancel_active().await;
        assert_eq!(cancelled, 1);

        let res = handle.await.unwrap();
        assert!(matches!(
            res,
            Err(crate::executor::ExecutorError::Cancelled)
        ));
    }

    #[tokio::test]
    async fn app_ws_enforces_token_origin_and_replays_events_after_last_seq() {
        let policy = Arc::new(PolicyEngine::new(Duration::from_secs(5)));
        let token = generate_bearer_token().unwrap();
        let pending_p = Arc::clone(&policy);
        let hub = Arc::new(AppWsHub::new(
            token.clone(),
            vec!["app://agyd".to_string()],
            false,
            16,
            Arc::new(move || pending_p.pending_snapshots()),
        ));

        let s1 = hub.publish_acp_frame(Some("s1".into()), None, serde_json::json!({"n": 1}));
        let s2 = hub.publish_acp_frame(Some("s1".into()), None, serde_json::json!({"n": 2}));
        let s3 = hub.publish_acp_frame(Some("s1".into()), None, serde_json::json!({"n": 3}));
        assert_eq!((s1, s2, s3), (1, 2, 3));

        let (listener, addr) = bind_loopback_ws().await.unwrap();
        let (action_tx, _action_rx) = mpsc::channel(8);
        let (shutdown_tx, shutdown_rx) = watch::channel(false);
        let srv_task = tokio::spawn(serve_app_ws(
            listener,
            Arc::clone(&hub),
            action_tx,
            shutdown_rx,
        ));

        let url = format!("ws://{addr}/");

        // 1. Bad token must be rejected
        let mut bad_req = url.as_str().into_client_request().unwrap();
        bad_req
            .headers_mut()
            .insert("Authorization", "Bearer wrong".parse().unwrap());
        bad_req
            .headers_mut()
            .insert("Origin", "app://agyd".parse().unwrap());
        assert!(tokio_tungstenite::connect_async(bad_req).await.is_err());

        // 2. Bad origin must be rejected even with valid token
        let mut bad_origin = url.as_str().into_client_request().unwrap();
        bad_origin
            .headers_mut()
            .insert("Authorization", format!("Bearer {token}").parse().unwrap());
        bad_origin
            .headers_mut()
            .insert("Origin", "https://evil.example".parse().unwrap());
        assert!(tokio_tungstenite::connect_async(bad_origin).await.is_err());

        // 3. Valid token + allowed Origin succeeds and replays seq > 1
        let mut ok_req = url.as_str().into_client_request().unwrap();
        ok_req
            .headers_mut()
            .insert("Authorization", format!("Bearer {token}").parse().unwrap());
        ok_req
            .headers_mut()
            .insert("Origin", "app://agyd".parse().unwrap());

        let (ws, _) = tokio_tungstenite::connect_async(ok_req)
            .await
            .expect("valid ws connect");
        let (mut sink, mut stream) = ws.split();

        let hello = serde_json::json!({
            "type": "client_hello",
            "daemon_protocol_version": DAEMON_PROTOCOL_VERSION,
            "client_name": "test-client",
            "client_version": "0.1.0",
            "last_seen_seq": 1
        })
        .to_string();
        sink.send(Message::Text(hello.into())).await.unwrap();

        let mut received = Vec::new();
        for _ in 0..5 {
            if let Some(Ok(Message::Text(txt))) = stream.next().await {
                let v: Value = serde_json::from_str(txt.as_str()).unwrap();
                received.push(v);
            }
        }

        assert_eq!(received[0]["type"], "server_hello");
        assert_eq!(
            received[0]["daemon_protocol_version"],
            DAEMON_PROTOCOL_VERSION
        );
        assert_eq!(received[1]["type"], "replay_begin");
        assert_eq!(received[1]["event_count"], 2);
        assert_eq!(received[2]["seq"], 2);
        assert_eq!(received[3]["seq"], 3);
        assert_eq!(received[4]["type"], "replay_end");

        let _ = serde_json::from_str::<ClientMessage>(r#"{"type":"status_request"}"#).unwrap();
        let prompt_msg = serde_json::from_str::<ClientMessage>(
            r#"{"type":"prompt","work_dir":"/data/local/tmp/agyd/workspace","text":"hello"}"#,
        )
        .unwrap();
        assert!(matches!(
            prompt_msg,
            ClientMessage::Prompt {
                session_id: None,
                work_dir: Some(_),
                ..
            }
        ));

        let init_val: Value = serde_json::from_str(&build_initialize_request_json(1)).unwrap();
        assert_eq!(init_val["method"], "initialize");
        assert_eq!(init_val["params"]["protocolVersion"], 1);

        let new_val: Value =
            serde_json::from_str(&build_session_new_request_json(2, "/tmp/ws")).unwrap();
        assert_eq!(new_val["method"], "session/new");
        assert_eq!(new_val["params"]["cwd"], "/tmp/ws");
        assert_eq!(new_val["params"]["mcpServers"], serde_json::json!([]));

        let prompt_val: Value =
            serde_json::from_str(&build_session_prompt_request_json(3, "sid-1", "hi")).unwrap();
        assert_eq!(prompt_val["method"], "session/prompt");
        assert_eq!(prompt_val["params"]["sessionId"], "sid-1");
        assert_eq!(prompt_val["params"]["prompt"][0]["text"], "hi");

        let _ = shutdown_tx.send(true);
        let _ = srv_task.await;
    }
}
