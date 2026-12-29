use crate::config::DAEMON_PROTOCOL_VERSION;
use crate::executor::InputOverlayEvent;
use crate::policy::{ApprovalDecision, ApprovalOutcome, ApprovalPayload, unix_now_ms};
use crate::usage::{ContextWindowUsage, SessionUsage, TurnUsage};
use anyhow::{Context, Result};
use base64::Engine;
use futures_util::{SinkExt, StreamExt};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::VecDeque;
use std::fs::OpenOptions;
use std::io::Write;
use std::net::SocketAddr;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tokio::sync::{broadcast, mpsc, watch};
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::tungstenite::handshake::server::{ErrorResponse, Request, Response};
use tokio_tungstenite::tungstenite::http::StatusCode;

/// Exact schema of `/data/user/0/<package>/files/runtime.json`.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct RuntimeJson {
    pub port: u16,
    pub token: String,
    pub pid: u32,
    pub daemon_protocol_version: u32,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TurnState {
    #[default]
    Idle,
    Running,
    AwaitingApproval,
    Cancelling,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ActiveTurnStatus {
    pub state: TurnState,
    pub session_id: Option<String>,
    pub turn_id: Option<String>,
    pub started_at_ms: Option<u64>,
    pub step_count: Option<u64>,
    pub active_tool: Option<String>,
    pub cancel_requested: bool,
}

impl ActiveTurnStatus {
    /// Returns `true` if a turn is currently executing or awaiting approval (blocks unsafe upgrades).
    pub fn has_active_turn(&self) -> bool {
        !matches!(self.state, TurnState::Idle)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DaemonCapabilities {
    pub replay: bool,
    pub helper_dex_active: bool,
    pub quota_query_enabled: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DaemonStatusSnapshot {
    pub daemon_protocol_version: u32,
    pub daemon_version: String,
    pub agy_version: Option<String>,
    pub pid: u32,
    pub active_turn: ActiveTurnStatus,
    pub has_active_turn: bool,
    pub latest_seq: u64,
    pub earliest_replay_seq: u64,
    pub pending_approvals: Vec<ApprovalPayload>,
    pub capabilities: DaemonCapabilities,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum EmergencyStopMode {
    CancelTurn,
    ForceKillProcessGroup,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum EmergencyStopStage {
    AcpCancelSent,
    GracePeriodWaiting,
    SigtermPgid,
    SigkillPgid,
    Settled,
    NoActiveTurn,
}

/// Client -> Server messages matching `protocol/daemon-ws.schema.json`.
#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ClientMessage {
    ClientHello {
        daemon_protocol_version: u32,
        client_name: String,
        client_version: String,
        #[serde(default)]
        last_seen_seq: Option<u64>,
    },
    ReplayRequest {
        after_seq: u64,
        #[serde(default = "default_max_replay")]
        max_events: usize,
    },
    ApprovalResponse {
        approval_id: String,
        decision: ApprovalDecision,
        #[serde(default)]
        selected_option_id: Option<String>,
        #[serde(default)]
        reason: Option<String>,
    },
    EmergencyStop {
        request_id: String,
        #[serde(default)]
        session_id: Option<String>,
        #[serde(default)]
        turn_id: Option<String>,
        mode: EmergencyStopMode,
        #[serde(default)]
        reason: Option<String>,
    },
    Ping {
        timestamp_ms: u64,
    },
    /// Lightweight status inquiry (for pre-upgrade active-turn verification).
    StatusRequest,
    /// Export redacted diagnostics bundle (version, config, recent logs).
    ExportDiagnostics {
        request_id: String,
    },
    /// Probe static `mcp_config.json` paths and generate `mcpServers.agyd` snippet.
    McpConfigProbe {
        request_id: String,
    },
    /// Safely back up and merge `mcpServers.agyd` into static `mcp_config.json`.
    McpConfigApply {
        request_id: String,
        #[serde(default)]
        target_path: Option<String>,
    },
    /// Send a user prompt into the active (or newly created) ACP session.
    Prompt {
        #[serde(default)]
        session_id: Option<String>,
        #[serde(default)]
        work_dir: Option<String>,
        text: String,
        #[serde(default)]
        model: Option<String>,
        #[serde(default)]
        thought_level: Option<String>,
    },
    /// Query saved historical sessions natively via ACP `session/list`.
    SessionList {
        request_id: String,
    },
    /// Load and replay a historical session natively via ACP `session/load`.
    SessionLoad {
        request_id: String,
        session_id: String,
        #[serde(default)]
        work_dir: Option<String>,
    },
    /// Update a session config option natively via ACP `session/set_config_option` (e.g. `model`).
    SessionSetConfig {
        request_id: String,
        #[serde(default)]
        session_id: Option<String>,
        config_id: String,
        value: String,
    },
    /// Query official account quota & remaining balance via `agy usage --json`.
    AccountUsage {
        request_id: String,
        #[serde(default)]
        force_refresh: bool,
    },
    /// Query reconciled token usage (`turn_usage` & `session_usage`) from native `transcript_full.jsonl`.
    SessionUsage {
        request_id: String,
        #[serde(default)]
        session_id: Option<String>,
    },
    /// Update the daemon's approval policy mode (`ask`, `auto`, `full_su`).
    SetPolicyMode {
        mode: crate::policy::SessionPolicyMode,
        #[serde(default)]
        session_id: Option<String>,
    },
    WorkspaceList {
        request_id: String,
        #[serde(default)]
        work_dir: Option<String>,
        #[serde(default)]
        touched_paths: Vec<String>,
    },
    WorkspaceRead {
        request_id: String,
        path: String,
        #[serde(default)]
        work_dir: Option<String>,
    },
    WorkspaceDirs {
        request_id: String,
        #[serde(default)]
        path: Option<String>,
    },
    WorkspaceMkdir {
        request_id: String,
        parent_path: String,
        folder_name: String,
    },
    TokenHeatmap {
        request_id: String,
        #[serde(default = "default_heatmap_range_days")]
        range_days: u32,
        #[serde(default)]
        tz_offset_minutes: i32,
    },
}

fn default_heatmap_range_days() -> u32 {
    365
}

fn default_max_replay() -> usize {
    500
}

/// Action forwarded from WebSocket client connections into the main daemon orchestrator.
#[derive(Debug, Clone)]
pub enum WsClientAction {
    ApprovalResponse {
        approval_id: String,
        decision: ApprovalDecision,
        selected_option_id: Option<String>,
        reason: Option<String>,
    },
    EmergencyStop {
        request_id: String,
        session_id: Option<String>,
        turn_id: Option<String>,
        mode: EmergencyStopMode,
        reason: Option<String>,
    },
    ExportDiagnostics {
        request_id: String,
    },
    McpConfigProbe {
        request_id: String,
    },
    McpConfigApply {
        request_id: String,
        target_path: Option<String>,
    },
    Prompt {
        session_id: Option<String>,
        work_dir: Option<String>,
        text: String,
        model: Option<String>,
        thought_level: Option<String>,
    },
    SessionList {
        request_id: String,
    },
    SessionLoad {
        request_id: String,
        session_id: String,
        work_dir: Option<String>,
    },
    SessionSetConfig {
        request_id: String,
        session_id: Option<String>,
        config_id: String,
        value: String,
    },
    AccountUsage {
        request_id: String,
        force_refresh: bool,
    },
    SessionUsage {
        request_id: String,
        session_id: Option<String>,
    },
    SetPolicyMode {
        mode: crate::policy::SessionPolicyMode,
        session_id: Option<String>,
    },
    WorkspaceList {
        request_id: String,
        work_dir: Option<String>,
        touched_paths: Vec<String>,
    },
    WorkspaceRead {
        request_id: String,
        path: String,
        work_dir: Option<String>,
    },
    WorkspaceDirs {
        request_id: String,
        path: Option<String>,
    },
    WorkspaceMkdir {
        request_id: String,
        parent_path: String,
        folder_name: String,
    },
    TokenHeatmap {
        request_id: String,
        range_days: u32,
        tz_offset_minutes: i32,
    },
}

/// Server -> Client sequenced event payloads.
#[derive(Debug, Clone, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum SequencedPayload {
    TurnStatus {
        seq: u64,
        timestamp_ms: u64,
        active_turn: ActiveTurnStatus,
    },
    ApprovalRequest {
        seq: u64,
        timestamp_ms: u64,
        approval: ApprovalPayload,
    },
    ApprovalResolved {
        seq: u64,
        timestamp_ms: u64,
        approval_id: String,
        outcome: ApprovalOutcome,
    },
    EmergencyStopAck {
        seq: u64,
        timestamp_ms: u64,
        request_id: String,
        session_id: Option<String>,
        turn_id: Option<String>,
        stage: EmergencyStopStage,
        settled: bool,
        message: Option<String>,
    },
    AcpFrame {
        seq: u64,
        timestamp_ms: u64,
        session_id: Option<String>,
        turn_id: Option<String>,
        frame: Value,
    },
    ToolProgress {
        seq: u64,
        timestamp_ms: u64,
        session_id: Option<String>,
        turn_id: Option<String>,
        call_id: String,
        tool_name: String,
        stage: String,
        #[serde(skip_serializing_if = "Option::is_none")]
        overlay: Option<InputOverlayEvent>,
    },
    RpcResult {
        seq: u64,
        timestamp_ms: u64,
        request_id: String,
        rpc: String,
        ok: bool,
        payload: Value,
    },
}

#[derive(Debug, Clone)]
pub struct BufferedEvent {
    pub seq: u64,
    pub json: String,
}

#[derive(Debug, Clone)]
pub struct ReplaySlice {
    pub requested_after_seq: u64,
    pub gap_detected: bool,
    pub earliest_available_seq: u64,
    pub events: Vec<BufferedEvent>,
}

/// Fixed-capacity ring buffer assigning strictly monotonic sequence numbers.
pub struct EventRingBuffer {
    capacity: usize,
    next_seq: u64,
    entries: VecDeque<BufferedEvent>,
}

impl EventRingBuffer {
    pub fn new(capacity: usize) -> Self {
        Self {
            capacity: capacity.max(1),
            next_seq: 1,
            entries: VecDeque::with_capacity(capacity.max(1)),
        }
    }

    pub fn latest_seq(&self) -> u64 {
        self.next_seq.saturating_sub(1)
    }

    pub fn earliest_available_seq(&self) -> u64 {
        self.entries.front().map(|e| e.seq).unwrap_or(0)
    }

    pub fn push_with<F>(&mut self, build: F) -> BufferedEvent
    where
        F: FnOnce(u64) -> String,
    {
        let seq = self.next_seq;
        self.next_seq = self.next_seq.saturating_add(1);
        let json = build(seq);
        let event = BufferedEvent { seq, json };
        if self.entries.len() == self.capacity {
            self.entries.pop_front();
        }
        self.entries.push_back(event.clone());
        event
    }

    /// Return buffered events strictly after `after_seq`, reporting whether eviction caused a gap.
    pub fn replay_after(&self, after_seq: u64, max_events: usize) -> ReplaySlice {
        let earliest = self.earliest_available_seq();
        let latest = self.latest_seq();
        let gap_detected = earliest > 1 && after_seq < earliest.saturating_sub(1);

        let limit = max_events.clamp(1, 2000);
        let events = if after_seq >= latest {
            Vec::new()
        } else {
            self.entries
                .iter()
                .filter(|e| e.seq > after_seq)
                .take(limit)
                .cloned()
                .collect()
        };

        ReplaySlice {
            requested_after_seq: after_seq,
            gap_detected,
            earliest_available_seq: earliest,
            events,
        }
    }
}

/// Generate a 256-bit (32-byte) cryptographically random Bearer Token (base64url, 43 chars).
pub fn generate_bearer_token() -> Result<String> {
    let mut bytes = [0u8; 32];
    fill_random_bytes(&mut bytes)?;
    Ok(base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(bytes))
}

#[cfg(unix)]
fn fill_random_bytes(buf: &mut [u8]) -> Result<()> {
    use std::io::Read;
    let mut f = std::fs::File::open("/dev/urandom").context("failed to open /dev/urandom")?;
    f.read_exact(buf)
        .context("failed to read 256-bit token from /dev/urandom")?;
    Ok(())
}

#[cfg(not(unix))]
fn fill_random_bytes(buf: &mut [u8]) -> Result<()> {
    // Non-Unix development/test host fallback (Linux/Android production builds always use /dev/urandom).
    use std::collections::hash_map::RandomState;
    use std::hash::{BuildHasher, Hasher};
    for chunk in buf.chunks_mut(8) {
        let mut h = RandomState::new().build_hasher();
        h.write_u64(unix_now_ms());
        let v = h.finish().to_le_bytes();
        chunk.copy_from_slice(&v[..chunk.len()]);
    }
    Ok(())
}

/// Constant-time byte-slice comparison (no early exit on mismatch).
pub fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    let max_len = a.len().max(b.len());
    let mut diff: u8 = u8::from(a.len() != b.len());
    for i in 0..max_len {
        let ab = *a.get(i).unwrap_or(&0);
        let bb = *b.get(i).unwrap_or(&0);
        diff |= ab ^ bb;
    }
    std::hint::black_box(diff) == 0
}

/// Verify an HTTP `Authorization: Bearer <token>` header in constant time.
pub fn verify_bearer_header(header_val: Option<&str>, expected_token: &str) -> bool {
    let Some(raw) = header_val else {
        return false;
    };
    let Some(presented) = raw.strip_prefix("Bearer ") else {
        return false;
    };
    constant_time_eq(presented.as_bytes(), expected_token.as_bytes())
}

/// Verify HTTP `Origin` header to protect loopback WebSocket against CSWSH.
pub fn verify_origin(
    origin_header: Option<&str>,
    allowed_origins: &[String],
    allow_missing_origin: bool,
) -> bool {
    match origin_header {
        None => allow_missing_origin,
        Some(origin) => allowed_origins.iter().any(|allowed| allowed == origin),
    }
}

/// Atomically write `{ port, token, pid, daemon_protocol_version }` to `runtime.json`:
/// 1. Write sibling `.runtime.json.tmp` with mode `0o600` and `sync_all()`.
/// 2. `chown` to App UID/GID on Unix (when known or dynamically `stat`-ed from parent dir).
/// 3. Atomic same-directory `rename` to `runtime.json`.
pub fn write_runtime_json_atomic(
    final_path: &Path,
    info: &RuntimeJson,
    explicit_app_uid: Option<u32>,
    explicit_app_gid: Option<u32>,
) -> Result<()> {
    let parent = final_path
        .parent()
        .context("runtime.json path must have a parent directory")?;
    std::fs::create_dir_all(parent)
        .with_context(|| format!("failed to create runtime.json parent {}", parent.display()))?;

    let tmp_path = parent.join(".runtime.json.tmp");
    let serialized = serde_json::to_vec_pretty(info)?;

    let mut opts = OpenOptions::new();
    opts.create(true).write(true).truncate(true);

    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }

    let mut file = opts
        .open(&tmp_path)
        .with_context(|| format!("failed to create {}", tmp_path.display()))?;
    file.write_all(&serialized)?;
    file.sync_all()?;
    drop(file);

    #[cfg(unix)]
    {
        use std::os::unix::fs::{MetadataExt, PermissionsExt, chown};
        std::fs::set_permissions(&tmp_path, std::fs::Permissions::from_mode(0o600))
            .with_context(|| format!("failed to chmod 0600 on {}", tmp_path.display()))?;

        // Resolve target App UID/GID from explicit override or parent `/data/user/0/<pkg>/files` owner.
        let (uid, gid) = match (explicit_app_uid, explicit_app_gid) {
            (Some(u), Some(g)) => (Some(u), Some(g)),
            _ => match std::fs::metadata(parent) {
                Ok(meta) => (
                    explicit_app_uid.or(Some(meta.uid())),
                    explicit_app_gid.or(Some(meta.gid())),
                ),
                Err(_) => (explicit_app_uid, explicit_app_gid),
            },
        };

        // SAFETY: `geteuid()` is a standard POSIX query; only `chown` when running as UID 0.
        if unsafe { libc::geteuid() } == 0
            && let Err(err) = chown(&tmp_path, uid, gid)
        {
            tracing::warn!(
                error = %err,
                path = %tmp_path.display(),
                ?uid,
                ?gid,
                "failed to chown .runtime.json.tmp to App UID/GID"
            );
        }
    }

    #[cfg(not(unix))]
    {
        let _ = (explicit_app_uid, explicit_app_gid);
    }

    std::fs::rename(&tmp_path, final_path).with_context(|| {
        format!(
            "failed atomic rename {} -> {}",
            tmp_path.display(),
            final_path.display()
        )
    })?;

    Ok(())
}

/// Shared state & event broadcaster for the loopback App WebSocket server.
pub struct AppWsHub {
    token: std::sync::RwLock<String>,
    allowed_origins: Vec<String>,
    allow_missing_origin: bool,
    ring: Mutex<EventRingBuffer>,
    active_turn: Mutex<ActiveTurnStatus>,
    agy_version: Mutex<Option<String>>,
    quota_query_enabled: AtomicBool,
    pending_provider: Arc<dyn Fn() -> Vec<ApprovalPayload> + Send + Sync>,
    live_tx: broadcast::Sender<BufferedEvent>,
}

impl AppWsHub {
    pub fn new(
        token: String,
        allowed_origins: Vec<String>,
        allow_missing_origin: bool,
        ring_capacity: usize,
        pending_provider: Arc<dyn Fn() -> Vec<ApprovalPayload> + Send + Sync>,
    ) -> Self {
        let (live_tx, _) = broadcast::channel(ring_capacity.clamp(64, 4096));
        Self {
            token: std::sync::RwLock::new(token),
            allowed_origins,
            allow_missing_origin,
            ring: Mutex::new(EventRingBuffer::new(ring_capacity)),
            active_turn: Mutex::new(ActiveTurnStatus::default()),
            agy_version: Mutex::new(None),
            quota_query_enabled: AtomicBool::new(true),
            pending_provider,
            live_tx,
        }
    }

    pub fn set_quota_query_enabled(&self, enabled: bool) {
        self.quota_query_enabled.store(enabled, Ordering::Relaxed);
    }

    pub fn token_string(&self) -> String {
        self.token
            .read()
            .map(|g| g.clone())
            .unwrap_or_default()
    }

    pub fn set_token(&self, new_token: String) {
        if let Ok(mut guard) = self.token.write() {
            *guard = new_token;
        }
    }

    pub fn agy_version_string(&self) -> Option<String> {
        self.agy_version.lock().ok().and_then(|g| g.clone())
    }

    pub fn set_agy_version(&self, version: Option<String>) {
        if let Ok(mut guard) = self.agy_version.lock() {
            *guard = version;
        }
    }

    pub fn update_active_turn(&self, status: ActiveTurnStatus) -> u64 {
        if let Ok(mut guard) = self.active_turn.lock() {
            *guard = status.clone();
        }
        self.publish(|seq| {
            serde_json::to_string(&SequencedPayload::TurnStatus {
                seq,
                timestamp_ms: unix_now_ms(),
                active_turn: status,
            })
            .unwrap_or_else(|_| "{}".to_string())
        })
    }

    pub fn active_turn(&self) -> ActiveTurnStatus {
        self.active_turn
            .lock()
            .map(|g| g.clone())
            .unwrap_or_default()
    }

    pub fn has_active_turn(&self) -> bool {
        self.active_turn().has_active_turn()
    }

    pub fn publish_approval_request(&self, approval: ApprovalPayload) -> u64 {
        self.publish(|seq| {
            serde_json::to_string(&SequencedPayload::ApprovalRequest {
                seq,
                timestamp_ms: unix_now_ms(),
                approval,
            })
            .unwrap_or_else(|_| "{}".to_string())
        })
    }

    pub fn publish_approval_resolved(&self, approval_id: String, outcome: ApprovalOutcome) -> u64 {
        self.publish(|seq| {
            serde_json::to_string(&SequencedPayload::ApprovalResolved {
                seq,
                timestamp_ms: unix_now_ms(),
                approval_id,
                outcome,
            })
            .unwrap_or_else(|_| "{}".to_string())
        })
    }

    pub fn publish_emergency_stop_ack(
        &self,
        request_id: String,
        session_id: Option<String>,
        turn_id: Option<String>,
        stage: EmergencyStopStage,
        settled: bool,
        message: Option<String>,
    ) -> u64 {
        self.publish(|seq| {
            serde_json::to_string(&SequencedPayload::EmergencyStopAck {
                seq,
                timestamp_ms: unix_now_ms(),
                request_id,
                session_id,
                turn_id,
                stage,
                settled,
                message,
            })
            .unwrap_or_else(|_| "{}".to_string())
        })
    }

    pub fn publish_acp_frame(
        &self,
        session_id: Option<String>,
        turn_id: Option<String>,
        frame: Value,
    ) -> u64 {
        self.publish(|seq| {
            serde_json::to_string(&SequencedPayload::AcpFrame {
                seq,
                timestamp_ms: unix_now_ms(),
                session_id,
                turn_id,
                frame,
            })
            .unwrap_or_else(|_| "{}".to_string())
        })
    }

    pub fn publish_tool_progress(
        &self,
        session_id: Option<String>,
        turn_id: Option<String>,
        call_id: String,
        tool_name: String,
        stage: String,
        overlay: Option<InputOverlayEvent>,
    ) -> u64 {
        self.publish(|seq| {
            serde_json::to_string(&SequencedPayload::ToolProgress {
                seq,
                timestamp_ms: unix_now_ms(),
                session_id,
                turn_id,
                call_id,
                tool_name,
                stage,
                overlay,
            })
            .unwrap_or_else(|_| "{}".to_string())
        })
    }

    pub fn publish_rpc_result(
        &self,
        request_id: String,
        rpc: String,
        ok: bool,
        payload: Value,
    ) -> u64 {
        self.publish(|seq| {
            serde_json::to_string(&SequencedPayload::RpcResult {
                seq,
                timestamp_ms: unix_now_ms(),
                request_id,
                rpc,
                ok,
                payload,
            })
            .unwrap_or_else(|_| "{}".to_string())
        })
    }

    pub fn publish_usage_update(&self, used_tokens: u64, max_tokens: u64) -> u64 {
        let ctx = ContextWindowUsage::from_counts(Some(used_tokens), Some(max_tokens));
        let active = self.active_turn();
        self.publish_usage_update_full(
            active.session_id,
            active.turn_id,
            "acp_live",
            Some(ctx),
            None,
            None,
        )
    }

    /// Publish a structured `usage_update` event strictly separating `context_window`,
    /// `turn_usage`, and `session_usage` (per `AGENTS.md` §4 and `protocol/daemon-ws.schema.json`).
    pub fn publish_usage_update_full(
        &self,
        session_id: Option<String>,
        turn_id: Option<String>,
        source: &str,
        context_window: Option<ContextWindowUsage>,
        turn_usage: Option<TurnUsage>,
        session_usage: Option<SessionUsage>,
    ) -> u64 {
        let source_owned = source.to_string();
        self.publish(|seq| {
            let mut obj = serde_json::Map::new();
            obj.insert(
                "type".to_string(),
                Value::String("usage_update".to_string()),
            );
            obj.insert("seq".to_string(), Value::from(seq));
            obj.insert("timestamp_ms".to_string(), Value::from(unix_now_ms()));
            if let Some(sid) = session_id {
                obj.insert("session_id".to_string(), Value::String(sid));
            }
            if let Some(tid) = turn_id {
                obj.insert("turn_id".to_string(), Value::String(tid));
            }
            obj.insert("source".to_string(), Value::String(source_owned));
            if let Some(ctx) = context_window
                && let Ok(v) = serde_json::to_value(ctx)
            {
                obj.insert("context_window".to_string(), v);
            }
            if let Some(tu) = turn_usage
                && let Ok(v) = serde_json::to_value(tu)
            {
                obj.insert("turn_usage".to_string(), v);
            }
            if let Some(su) = session_usage
                && let Ok(v) = serde_json::to_value(su)
            {
                obj.insert("session_usage".to_string(), v);
            }
            Value::Object(obj).to_string()
        })
    }

    pub fn publish_error_event(&self, code: &str, message: &str, recoverable: bool) -> u64 {
        let code = code.to_string();
        let message = message.to_string();
        self.publish(|seq| {
            serde_json::json!({
                "type": "error",
                "seq": seq,
                "timestamp_ms": unix_now_ms(),
                "code": code,
                "message": message,
                "recoverable": recoverable
            })
            .to_string()
        })
    }

    pub fn publish<F>(&self, build: F) -> u64
    where
        F: FnOnce(u64) -> String,
    {
        let event = {
            let mut ring = self.ring.lock().expect("ring buffer mutex poisoned");
            ring.push_with(build)
        };
        let seq = event.seq;
        let _ = self.live_tx.send(event);
        seq
    }

    pub fn replay_after(&self, after_seq: u64, max_events: usize) -> ReplaySlice {
        let ring = self.ring.lock().expect("ring buffer mutex poisoned");
        ring.replay_after(after_seq, max_events)
    }

    pub fn status_snapshot(&self) -> DaemonStatusSnapshot {
        let (latest_seq, earliest_replay_seq) = {
            let ring = self.ring.lock().expect("ring buffer mutex poisoned");
            (ring.latest_seq(), ring.earliest_available_seq())
        };
        let active_turn = self.active_turn();
        let has_active_turn = active_turn.has_active_turn();
        let agy_version = self.agy_version.lock().ok().and_then(|g| g.clone());

        DaemonStatusSnapshot {
            daemon_protocol_version: DAEMON_PROTOCOL_VERSION,
            daemon_version: env!("CARGO_PKG_VERSION").to_string(),
            agy_version,
            pid: std::process::id(),
            active_turn,
            has_active_turn,
            latest_seq,
            earliest_replay_seq,
            pending_approvals: (self.pending_provider)(),
            capabilities: DaemonCapabilities {
                replay: true,
                helper_dex_active: false,
                quota_query_enabled: self.quota_query_enabled.load(Ordering::Relaxed),
            },
        }
    }

    pub fn server_hello_json(&self) -> String {
        let snap = self.status_snapshot();
        serde_json::json!({
            "type": "server_hello",
            "daemon_protocol_version": snap.daemon_protocol_version,
            "daemon_version": snap.daemon_version,
            "agy_version": snap.agy_version,
            "pid": snap.pid,
            "active_turn": snap.active_turn,
            "latest_seq": snap.latest_seq,
            "earliest_replay_seq": snap.earliest_replay_seq,
            "pending_approvals": snap.pending_approvals,
            "capabilities": snap.capabilities
        })
        .to_string()
    }
}

/// Bind a WebSocket TCP listener on `<bind_addr>:<port>` and return the bound listener and address.
pub async fn bind_ws(bind_addr: &str, port: u16) -> Result<(TcpListener, SocketAddr)> {
    let target = format!("{bind_addr}:{port}");
    let listener = TcpListener::bind(&target)
        .await
        .with_context(|| format!("failed to bind WebSocket listener on {target}"))?;
    let addr = listener.local_addr()?;
    Ok((listener, addr))
}

/// Bind `127.0.0.1:0` and return the bound listener and local address.
pub async fn bind_loopback_ws() -> Result<(TcpListener, SocketAddr)> {
    bind_ws("127.0.0.1", 0).await
}

/// Run the authenticated loopback WebSocket accept loop.
pub async fn serve_app_ws(
    listener: TcpListener,
    hub: Arc<AppWsHub>,
    action_tx: mpsc::Sender<WsClientAction>,
    mut shutdown: watch::Receiver<bool>,
) -> Result<()> {
    let local_addr = listener.local_addr()?;
    tracing::info!(addr = %local_addr, "loopback App WebSocket server listening");

    loop {
        tokio::select! {
            _ = shutdown.changed() => {
                if *shutdown.borrow() {
                    break;
                }
            }
            accepted = listener.accept() => {
                let (tcp_stream, peer) = match accepted {
                    Ok(pair) => pair,
                    Err(err) => {
                        tracing::warn!(error = %err, "failed to accept loopback WS TCP connection");
                        continue;
                    }
                };

                let hub = Arc::clone(&hub);
                let action_tx = action_tx.clone();
                tokio::spawn(async move {
                    if let Err(err) = handle_ws_client(tcp_stream, peer, hub, action_tx).await {
                        tracing::debug!(peer = %peer, error = %err, "WebSocket client disconnected");
                    }
                });
            }
        }
    }

    Ok(())
}

async fn handle_ws_client(
    tcp_stream: tokio::net::TcpStream,
    peer: SocketAddr,
    hub: Arc<AppWsHub>,
    action_tx: mpsc::Sender<WsClientAction>,
) -> Result<()> {
    let expected_token = hub.token_string();
    let allowed_origins = hub.allowed_origins.clone();
    let allow_missing_origin = hub.allow_missing_origin;

    let callback =
        move |req: &Request, resp: Response| -> std::result::Result<Response, ErrorResponse> {
            let auth_header = req
                .headers()
                .get("authorization")
                .and_then(|v| v.to_str().ok());
            if !verify_bearer_header(auth_header, &expected_token) {
                tracing::warn!(peer = %peer, "rejecting WS handshake: invalid Bearer token");
                let err_resp = tokio_tungstenite::tungstenite::http::Response::builder()
                    .status(StatusCode::UNAUTHORIZED)
                    .body(Some("unauthorized".to_string()))
                    .expect("valid 401 response");
                return Err(err_resp);
            }

            let origin_header = req.headers().get("origin").and_then(|v| v.to_str().ok());
            if !verify_origin(origin_header, &allowed_origins, allow_missing_origin) {
                tracing::warn!(
                    peer = %peer,
                    origin = ?origin_header,
                    "rejecting WS handshake: disallowed Origin"
                );
                let err_resp = tokio_tungstenite::tungstenite::http::Response::builder()
                    .status(StatusCode::FORBIDDEN)
                    .body(Some("forbidden origin".to_string()))
                    .expect("valid 403 response");
                return Err(err_resp);
            }

            Ok(resp)
        };

    let ws_stream = tokio_tungstenite::accept_hdr_async(tcp_stream, callback)
        .await
        .context("WebSocket handshake rejected or failed")?;

    tracing::info!(peer = %peer, "authenticated App WebSocket client connected");
    let (mut ws_sink, mut ws_read) = ws_stream.split();
    let mut live_rx = hub.live_tx.subscribe();
    let mut last_sent_seq: u64 = 0;
    // Do not stream live events until ClientHello completes its handshake and replay catch-up;
    // otherwise a live event with a newer seq can arrive before replay_slice and cause the client's
    // monotonic seq deduplicator to silently drop every replayed event.
    let mut hello_completed = false;

    loop {
        tokio::select! {
            live = live_rx.recv(), if hello_completed => {
                match live {
                    Ok(ev) => {
                        if ev.seq > last_sent_seq {
                            last_sent_seq = ev.seq;
                            ws_sink.send(Message::Text(ev.json.into())).await?;
                        }
                    }
                    Err(broadcast::error::RecvError::Lagged(skipped)) => {
                        tracing::warn!(peer = %peer, skipped, "WS client lagged behind live stream");
                        replay_all_after(&mut ws_sink, &hub, last_sent_seq, &mut last_sent_seq).await?;
                    }
                    Err(broadcast::error::RecvError::Closed) => break,
                }
            }
            incoming = ws_read.next() => {
                let Some(msg) = incoming else { break };
                let msg = msg?;
                match msg {
                    Message::Text(text) => {
                        match serde_json::from_str::<ClientMessage>(text.as_str()) {
                            Ok(ClientMessage::ClientHello {
                                daemon_protocol_version,
                                client_name,
                                client_version,
                                last_seen_seq,
                            }) => {
                                tracing::info!(
                                    peer = %peer,
                                    client_name,
                                    client_version,
                                    daemon_protocol_version,
                                    ?last_seen_seq,
                                    "received client_hello"
                                );
                                if daemon_protocol_version != DAEMON_PROTOCOL_VERSION {
                                    let err_json = serde_json::json!({
                                        "type": "error",
                                        "code": "protocol_version_mismatch",
                                        "message": format!(
                                            "unsupported daemon_protocol_version {}; expected {}",
                                            daemon_protocol_version, DAEMON_PROTOCOL_VERSION
                                        ),
                                        "recoverable": false
                                    })
                                    .to_string();
                                    ws_sink.send(Message::Text(err_json.into())).await?;
                                    break;
                                }
                                let hello = hub.server_hello_json();
                                ws_sink.send(Message::Text(hello.into())).await?;
                                if let Some(after_seq) = last_seen_seq {
                                    replay_all_after(&mut ws_sink, &hub, after_seq, &mut last_sent_seq).await?;
                                } else {
                                    last_sent_seq = hub.status_snapshot().latest_seq;
                                }
                                hello_completed = true;
                            }
                            Ok(ClientMessage::ReplayRequest { after_seq, max_events }) => {
                                let slice = hub.replay_after(after_seq, max_events);
                                send_replay_slice(&mut ws_sink, &hub, slice, &mut last_sent_seq).await?;
                            }
                            Ok(ClientMessage::ApprovalResponse {
                                approval_id,
                                decision,
                                selected_option_id,
                                reason,
                            }) => {
                                let _ = action_tx.send(WsClientAction::ApprovalResponse {
                                    approval_id,
                                    decision,
                                    selected_option_id,
                                    reason,
                                }).await;
                            }
                            Ok(ClientMessage::EmergencyStop {
                                request_id,
                                session_id,
                                turn_id,
                                mode,
                                reason,
                            }) => {
                                let _ = action_tx.send(WsClientAction::EmergencyStop {
                                    request_id,
                                    session_id,
                                    turn_id,
                                    mode,
                                    reason,
                                }).await;
                            }
                            Ok(ClientMessage::Ping { timestamp_ms }) => {
                                let pong = serde_json::json!({
                                    "type": "pong",
                                    "timestamp_ms": timestamp_ms
                                })
                                .to_string();
                                ws_sink.send(Message::Text(pong.into())).await?;
                            }
                            Ok(ClientMessage::StatusRequest) => {
                                let snap = hub.status_snapshot();
                                let resp = serde_json::json!({
                                    "type": "status_response",
                                    "status": snap
                                })
                                .to_string();
                                ws_sink.send(Message::Text(resp.into())).await?;
                            }
                            Ok(ClientMessage::ExportDiagnostics { request_id }) => {
                                let _ = action_tx
                                    .send(WsClientAction::ExportDiagnostics { request_id })
                                    .await;
                            }
                            Ok(ClientMessage::McpConfigProbe { request_id }) => {
                                let _ = action_tx
                                    .send(WsClientAction::McpConfigProbe { request_id })
                                    .await;
                            }
                            Ok(ClientMessage::McpConfigApply {
                                request_id,
                                target_path,
                            }) => {
                                let _ = action_tx
                                    .send(WsClientAction::McpConfigApply {
                                        request_id,
                                        target_path,
                                    })
                                    .await;
                            }
                            Ok(ClientMessage::Prompt {
                                session_id,
                                work_dir,
                                text,
                                model,
                                thought_level,
                            }) => {
                                let _ = action_tx
                                    .send(WsClientAction::Prompt {
                                        session_id,
                                        work_dir,
                                        text,
                                        model,
                                        thought_level,
                                    })
                                    .await;
                            }
                            Ok(ClientMessage::SessionList { request_id }) => {
                                let _ = action_tx
                                    .send(WsClientAction::SessionList { request_id })
                                    .await;
                            }
                            Ok(ClientMessage::SessionLoad {
                                request_id,
                                session_id,
                                work_dir,
                            }) => {
                                let _ = action_tx
                                    .send(WsClientAction::SessionLoad {
                                        request_id,
                                        session_id,
                                        work_dir,
                                    })
                                    .await;
                            }
                            Ok(ClientMessage::SessionSetConfig {
                                request_id,
                                session_id,
                                config_id,
                                value,
                            }) => {
                                let _ = action_tx
                                    .send(WsClientAction::SessionSetConfig {
                                        request_id,
                                        session_id,
                                        config_id,
                                        value,
                                    })
                                    .await;
                            }
                            Ok(ClientMessage::AccountUsage {
                                request_id,
                                force_refresh,
                            }) => {
                                let _ = action_tx
                                    .send(WsClientAction::AccountUsage {
                                        request_id,
                                        force_refresh,
                                    })
                                    .await;
                            }
                            Ok(ClientMessage::SessionUsage {
                                request_id,
                                session_id,
                            }) => {
                                let _ = action_tx
                                    .send(WsClientAction::SessionUsage {
                                        request_id,
                                        session_id,
                                    })
                                    .await;
                            }
                            Ok(ClientMessage::SetPolicyMode { mode, session_id }) => {
                                let _ = action_tx
                                    .send(WsClientAction::SetPolicyMode { mode, session_id })
                                    .await;
                            }
                            Ok(ClientMessage::WorkspaceList { request_id, work_dir, touched_paths }) => {
                                let _ = action_tx.send(WsClientAction::WorkspaceList { request_id, work_dir, touched_paths }).await;
                            }
                            Ok(ClientMessage::WorkspaceRead { request_id, path, work_dir }) => {
                                let _ = action_tx.send(WsClientAction::WorkspaceRead { request_id, path, work_dir }).await;
                            }
                            Ok(ClientMessage::WorkspaceDirs { request_id, path }) => {
                                let _ = action_tx.send(WsClientAction::WorkspaceDirs { request_id, path }).await;
                            }
                            Ok(ClientMessage::WorkspaceMkdir { request_id, parent_path, folder_name }) => {
                                let _ = action_tx.send(WsClientAction::WorkspaceMkdir { request_id, parent_path, folder_name }).await;
                            }
                            Ok(ClientMessage::TokenHeatmap { request_id, range_days, tz_offset_minutes }) => {
                                let _ = action_tx.send(WsClientAction::TokenHeatmap { request_id, range_days, tz_offset_minutes }).await;
                            }
                            Err(err) => {
                                let err_json = serde_json::json!({
                                    "type": "error",
                                    "code": "invalid_message",
                                    "message": format!("failed to parse client message: {err}"),
                                    "recoverable": true
                                })
                                .to_string();
                                ws_sink.send(Message::Text(err_json.into())).await?;
                            }
                        }
                    }
                    Message::Ping(payload) => {
                        ws_sink.send(Message::Pong(payload)).await?;
                    }
                    Message::Close(_) => break,
                    _ => {}
                }
            }
        }
    }

    Ok(())
}

async fn replay_all_after<S>(
    ws_sink: &mut S,
    hub: &AppWsHub,
    after_seq: u64,
    last_sent_seq: &mut u64,
) -> Result<()>
where
    S: SinkExt<Message, Error = tokio_tungstenite::tungstenite::Error> + Unpin,
{
    const CHUNK_SIZE: usize = 500;
    let mut cursor = after_seq;
    // Bound iterations so a continuously-producing stream cannot starve the live loop forever.
    for _ in 0..32 {
        let slice = hub.replay_after(cursor, CHUNK_SIZE);
        let count = slice.events.len();
        let next_cursor = slice.events.last().map(|e| e.seq).unwrap_or(cursor);
        send_replay_slice(ws_sink, hub, slice, last_sent_seq).await?;
        if count < CHUNK_SIZE || next_cursor <= cursor {
            break;
        }
        cursor = next_cursor;
    }
    Ok(())
}

async fn send_replay_slice<S>(
    ws_sink: &mut S,
    hub: &AppWsHub,
    slice: ReplaySlice,
    last_sent_seq: &mut u64,
) -> Result<()>
where
    S: SinkExt<Message, Error = tokio_tungstenite::tungstenite::Error> + Unpin,
{
    let begin = serde_json::json!({
        "type": "replay_begin",
        "requested_after_seq": slice.requested_after_seq,
        "gap_detected": slice.gap_detected,
        "earliest_available_seq": slice.earliest_available_seq,
        "event_count": slice.events.len()
    })
    .to_string();
    ws_sink.send(Message::Text(begin.into())).await?;

    let mut last_replayed = slice.requested_after_seq;
    for ev in slice.events {
        last_replayed = ev.seq;
        if ev.seq > *last_sent_seq {
            *last_sent_seq = ev.seq;
        }
        ws_sink.send(Message::Text(ev.json.into())).await?;
    }

    let live_seq = hub.status_snapshot().latest_seq;
    let end = serde_json::json!({
        "type": "replay_end",
        "last_replayed_seq": last_replayed,
        "live_seq": live_seq
    })
    .to_string();
    ws_sink.send(Message::Text(end.into())).await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn constant_time_token_comparison_and_bearer_verification() {
        let token = generate_bearer_token().expect("generate token");
        assert!(token.len() >= 43);

        assert!(constant_time_eq(b"secret-token-123", b"secret-token-123"));
        assert!(!constant_time_eq(b"secret-token-123", b"secret-token-124"));
        assert!(!constant_time_eq(b"secret-token-123", b"secret-token"));
        assert!(!constant_time_eq(b"", b"nonempty"));
        assert!(constant_time_eq(b"", b""));

        let auth = format!("Bearer {token}");
        assert!(verify_bearer_header(Some(&auth), &token));
        assert!(!verify_bearer_header(
            Some(&format!("Basic {token}")),
            &token
        ));
        assert!(!verify_bearer_header(Some("Bearer wrong"), &token));
        assert!(!verify_bearer_header(None, &token));
    }

    #[test]
    fn origin_validation_blocks_untrusted_web_origins() {
        let allowed = vec!["app://agyd".to_string(), "http://127.0.0.1".to_string()];
        assert!(verify_origin(Some("app://agyd"), &allowed, false));
        assert!(verify_origin(Some("http://127.0.0.1"), &allowed, false));
        assert!(!verify_origin(Some("https://evil.example"), &allowed, true));
        assert!(verify_origin(None, &allowed, true));
        assert!(!verify_origin(None, &allowed, false));
    }

    #[test]
    fn ring_buffer_replays_after_seq_and_detects_eviction_gap() {
        let mut ring = EventRingBuffer::new(3);
        for i in 1..=5 {
            let ev = ring.push_with(|seq| format!(r#"{{"seq":{seq},"n":{i}}}"#));
            assert_eq!(ev.seq, i);
        }
        assert_eq!(ring.earliest_available_seq(), 3);
        assert_eq!(ring.latest_seq(), 5);

        // Client last saw seq 3 -> no gap, receives 4 and 5
        let ok_slice = ring.replay_after(3, 10);
        assert!(!ok_slice.gap_detected);
        assert_eq!(
            ok_slice.events.iter().map(|e| e.seq).collect::<Vec<_>>(),
            vec![4, 5]
        );

        // Client last saw seq 1 -> seq 2 was evicted -> gap_detected = true, still delivers 3, 4, 5
        let gap_slice = ring.replay_after(1, 10);
        assert!(gap_slice.gap_detected);
        assert_eq!(gap_slice.earliest_available_seq, 3);
        assert_eq!(
            gap_slice.events.iter().map(|e| e.seq).collect::<Vec<_>>(),
            vec![3, 4, 5]
        );
    }

    #[test]
    fn atomic_runtime_json_write_creates_valid_file_and_cleans_tmp() {
        let dir = std::env::temp_dir().join(format!("agyd-rt-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let final_path = dir.join("runtime.json");

        let info = RuntimeJson {
            port: 43210,
            token: generate_bearer_token().unwrap(),
            pid: std::process::id(),
            daemon_protocol_version: DAEMON_PROTOCOL_VERSION,
        };
        write_runtime_json_atomic(&final_path, &info, None, None).expect("atomic write");

        assert!(final_path.exists());
        assert!(!dir.join(".runtime.json.tmp").exists());

        let loaded: RuntimeJson =
            serde_json::from_str(&std::fs::read_to_string(&final_path).unwrap()).unwrap();
        assert_eq!(loaded, info);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
