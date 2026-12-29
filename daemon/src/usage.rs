use crate::acp::proc::{AgyUsageExecOutcome, run_agy_usage_json};
use crate::config::ServeConfig;
use crate::policy::unix_now_ms;
use anyhow::Result;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::{BTreeMap, HashMap};
use std::fs::File;
use std::future::Future;
use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, UNIX_EPOCH};
use tokio::sync::Notify;

/// Memory TTL for `agy usage --json` results (within AGENTS.md §4's 60–120 s window).
pub const QUOTA_CACHE_TTL: Duration = Duration::from_secs(90);

/// Manual refresh debounce window for `account_usage` (AGENTS.md §4: ~10 s).
pub const QUOTA_MANUAL_DEBOUNCE: Duration = Duration::from_secs(10);

/// Guard cap per JSONL line while scanning `transcript_full.jsonl`.
const MAX_TRANSCRIPT_LINE_BYTES: usize = 8 * 1024 * 1024;

/// Child entry within a context window token breakdown category.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ContextTokenChild {
    pub name: String,
    pub num_tokens: u64,
}

/// Top-level category within an official context window token breakdown.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ContextTokenGroup {
    #[serde(rename = "type")]
    pub group_type: String,
    pub name: String,
    pub num_tokens: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source: Option<String>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub children: Vec<ContextTokenChild>,
}

/// Instantaneous context window fill (strictly distinct from cumulative session tokens).
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct ContextWindowUsage {
    pub used_tokens: Option<u64>,
    pub max_tokens: Option<u64>,
    pub fill_ratio: Option<f64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub cached_tokens: Option<u64>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub token_groups: Vec<ContextTokenGroup>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub breakdown_total_tokens: Option<u64>,
}

impl ContextWindowUsage {
    pub fn from_counts(used_tokens: Option<u64>, max_tokens: Option<u64>) -> Self {
        let fill_ratio = match (used_tokens, max_tokens) {
            (Some(used), Some(max)) if max > 0 => Some((used as f64 / max as f64).clamp(0.0, 1.0)),
            _ => None,
        };
        Self {
            used_tokens,
            max_tokens,
            fill_ratio,
            cached_tokens: None,
            token_groups: Vec::new(),
            breakdown_total_tokens: None,
        }
    }

    pub fn is_empty(&self) -> bool {
        self.used_tokens.is_none()
            && self.max_tokens.is_none()
            && self.fill_ratio.is_none()
            && self.cached_tokens.is_none()
            && self.token_groups.is_empty()
    }
}

/// Aggregated token usage across all tool-loop steps within a single prompt turn.
/// Unreported metrics strictly remain `None` (`null`), NEVER substituted with `0`.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct TurnUsage {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub turn_index: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub model: Option<String>,
    pub uncached_input_tokens: Option<u64>,
    pub cache_read_tokens: Option<u64>,
    pub cache_write_tokens: Option<u64>,
    pub output_tokens: Option<u64>,
    pub thinking_tokens: Option<u64>,
    pub step_count: Option<u64>,
}

impl TurnUsage {
    pub fn is_empty(&self) -> bool {
        self.uncached_input_tokens.is_none()
            && self.cache_read_tokens.is_none()
            && self.cache_write_tokens.is_none()
            && self.output_tokens.is_none()
            && self.thinking_tokens.is_none()
            && self.step_count.is_none()
    }

    pub fn add_step(&mut self, step: &StepTokenSample) {
        if let Some(m) = step
            .model
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            self.model = Some(m.to_string());
        }
        self.uncached_input_tokens =
            add_opt(self.uncached_input_tokens, step.uncached_input_tokens);
        self.cache_read_tokens = add_opt(self.cache_read_tokens, step.cache_read_tokens);
        self.cache_write_tokens = add_opt(self.cache_write_tokens, step.cache_write_tokens);
        self.output_tokens = add_opt(self.output_tokens, step.output_tokens);
        self.thinking_tokens = add_opt(self.thinking_tokens, step.thinking_tokens);
        self.step_count = Some(self.step_count.unwrap_or(0).saturating_add(1));
    }
}

/// Per-model cumulative subtotal within a session.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ModelUsageSubtotal {
    pub model: String,
    pub uncached_input_tokens: Option<u64>,
    pub cache_read_tokens: Option<u64>,
    pub cache_write_tokens: Option<u64>,
    pub output_tokens: Option<u64>,
    pub thinking_tokens: Option<u64>,
}

/// Cumulative session usage reconciled from native `transcript_full.jsonl`.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct SessionUsage {
    pub uncached_input_tokens: Option<u64>,
    pub cache_read_tokens: Option<u64>,
    pub cache_write_tokens: Option<u64>,
    pub output_tokens: Option<u64>,
    pub thinking_tokens: Option<u64>,
    pub turn_count: Option<u64>,
    pub step_count: Option<u64>,
    pub cache_hit_ratio: Option<f64>,
    pub by_model: Vec<ModelUsageSubtotal>,
    #[serde(default)]
    pub turns: Vec<TurnUsage>,
}

impl SessionUsage {
    pub fn is_empty(&self) -> bool {
        self.uncached_input_tokens.is_none()
            && self.cache_read_tokens.is_none()
            && self.cache_write_tokens.is_none()
            && self.output_tokens.is_none()
            && self.thinking_tokens.is_none()
            && self.turn_count.is_none()
            && self.step_count.is_none()
            && self.by_model.is_empty()
            && self.turns.is_empty()
    }
}

/// Parsed single-step token sample from either an ACP live frame or a transcript JSONL line.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct StepTokenSample {
    pub model: Option<String>,
    pub uncached_input_tokens: Option<u64>,
    pub cache_read_tokens: Option<u64>,
    pub cache_write_tokens: Option<u64>,
    pub output_tokens: Option<u64>,
    pub thinking_tokens: Option<u64>,
}

impl StepTokenSample {
    pub fn has_any_metric(&self) -> bool {
        self.uncached_input_tokens.is_some()
            || self.cache_read_tokens.is_some()
            || self.cache_write_tokens.is_some()
            || self.output_tokens.is_some()
            || self.thinking_tokens.is_some()
    }
}

/// Combined reconciled usage snapshot for one session.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct TranscriptUsageSnapshot {
    pub session_id: String,
    pub transcript_path: Option<String>,
    pub context_window: Option<ContextWindowUsage>,
    pub turn_usage: Option<TurnUsage>,
    pub session_usage: SessionUsage,
    /// Official `cache_read_tokens` from the latest single model step (NOT cumulative).
    #[serde(skip)]
    pub latest_step_cache_read_tokens: Option<u64>,
    /// Official prompt token footprint (`uncached_input + cache_read`) of the latest single model step,
    /// used solely to ensure stale pre-compaction cache counts are never attached to a compacted window.
    #[serde(skip)]
    pub latest_step_prompt_tokens: Option<u64>,
}

impl TranscriptUsageSnapshot {
    /// Merge an authoritative live ACP `context_window` with transcript-reconciled context metadata.
    /// Never fabricates `used_tokens` or `max_tokens`; only enriches `cached_tokens` from the
    /// latest single model step when consistent with the current window size.
    pub fn merge_context_window(
        &self,
        live_ctx: Option<ContextWindowUsage>,
    ) -> Option<ContextWindowUsage> {
        let mut merged = match (live_ctx, self.context_window.clone()) {
            (Some(live), Some(tctx)) => ContextWindowUsage {
                used_tokens: live.used_tokens.or(tctx.used_tokens),
                max_tokens: live.max_tokens.or(tctx.max_tokens),
                fill_ratio: live.fill_ratio.or(tctx.fill_ratio),
                cached_tokens: live.cached_tokens.or(tctx.cached_tokens),
                token_groups: if !live.token_groups.is_empty() {
                    live.token_groups
                } else {
                    tctx.token_groups
                },
                breakdown_total_tokens: live.breakdown_total_tokens.or(tctx.breakdown_total_tokens),
            },
            (Some(live), None) => live,
            (None, Some(tctx)) => tctx,
            (None, None) => return None,
        };

        if merged.fill_ratio.is_none()
            && let (Some(used), Some(max)) = (merged.used_tokens, merged.max_tokens)
            && max > 0
        {
            merged.fill_ratio = Some((used as f64 / max as f64).clamp(0.0, 1.0));
        }

        if merged.cached_tokens.is_none()
            && let (Some(used), Some(step_cached)) =
                (merged.used_tokens, self.latest_step_cache_read_tokens)
            && step_cached <= used
        {
            let stale_after_compaction = self
                .latest_step_prompt_tokens
                .is_some_and(|prompt_total| prompt_total > used.saturating_add(4096));
            if !stale_after_compaction {
                merged.cached_tokens = Some(step_cached);
            }
        }

        if merged.is_empty() {
            None
        } else {
            Some(merged)
        }
    }
}

/// Merge reconciled `turn_usage` from `transcript_full.jsonl` with live ACP `turnUsage` metadata,
/// preserving official fields that `transcript_full.jsonl` omits (e.g. `thinking_tokens`, `cache_write_tokens`).
pub fn merge_turn_usage(
    transcript_turn: Option<TurnUsage>,
    live_turn: Option<TurnUsage>,
) -> Option<TurnUsage> {
    match (transcript_turn, live_turn) {
        (Some(mut t), Some(live)) => {
            if t.model.is_none() {
                t.model = live.model;
            }
            if t.uncached_input_tokens.is_none() {
                t.uncached_input_tokens = live.uncached_input_tokens;
            }
            if t.cache_read_tokens.is_none() {
                t.cache_read_tokens = live.cache_read_tokens;
            }
            if t.cache_write_tokens.is_none() {
                t.cache_write_tokens = live.cache_write_tokens;
            }
            if t.output_tokens.is_none() {
                t.output_tokens = live.output_tokens;
            }
            if t.thinking_tokens.is_none() {
                t.thinking_tokens = live.thinking_tokens;
            }
            if t.step_count.is_none() {
                t.step_count = live.step_count;
            }
            Some(t)
        }
        (Some(t), None) => Some(t),
        (None, Some(live)) => Some(live),
        (None, None) => None,
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
struct FileCacheKey {
    path: PathBuf,
    mtime_ns: u128,
    file_size: u64,
}

/// Daemon-side cache for streaming `transcript_full.jsonl` parsing keyed by `(path, mtime, file_size)`.
#[derive(Default)]
pub struct TranscriptUsageStore {
    cache: Mutex<HashMap<PathBuf, (FileCacheKey, TranscriptUsageSnapshot)>>,
}

impl TranscriptUsageStore {
    pub fn new() -> Self {
        Self::default()
    }

    /// Locate and stream-parse `agy`'s native `transcript_full.jsonl` for `session_id`,
    /// reusing the cached summary when `(path, mtime, file_size)` is unchanged.
    pub fn get_session_usage(
        &self,
        home_dir: &Path,
        session_id: &str,
    ) -> Option<TranscriptUsageSnapshot> {
        let path = find_transcript_file(home_dir, session_id)?;
        self.parse_file_cached(&path, session_id).ok()
    }

    /// Parse a specific transcript file path with `(path, mtime, file_size)` caching.
    pub fn parse_file_cached(
        &self,
        path: &Path,
        session_id: &str,
    ) -> Result<TranscriptUsageSnapshot> {
        let meta = std::fs::metadata(path)?;
        let mtime_ns = meta
            .modified()
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let key = FileCacheKey {
            path: path.to_path_buf(),
            mtime_ns,
            file_size: meta.len(),
        };

        if let Ok(guard) = self.cache.lock()
            && let Some((cached_key, cached_snap)) = guard.get(path)
            && *cached_key == key
        {
            return Ok(cached_snap.clone());
        }

        let snap = parse_transcript_jsonl_file(path, session_id)?;
        if let Ok(mut guard) = self.cache.lock() {
            if guard.len() > 128 {
                guard.clear();
            }
            guard.insert(path.to_path_buf(), (key, snap.clone()));
        }
        Ok(snap)
    }
}

/// Candidate paths where official `agy` persists native `transcript_full.jsonl`.
pub fn find_transcript_file(home_dir: &Path, session_id: &str) -> Option<PathBuf> {
    let trimmed = session_id.trim();
    if trimmed.is_empty()
        || !trimmed
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
    {
        return None;
    }

    let roots = [
        home_dir
            .join(".gemini")
            .join("antigravity-cli")
            .join("brain"),
        home_dir.join(".gemini").join("antigravity").join("brain"),
    ];
    let log_names = ["transcript_full.jsonl", "transcript.jsonl"];

    for root in &roots {
        let logs_dir = root.join(trimmed).join(".system_generated").join("logs");
        for file_name in &log_names {
            let candidate = logs_dir.join(file_name);
            if candidate.is_file() {
                return Some(candidate);
            }
        }
    }
    None
}

/// Stream-parse a native `transcript_full.jsonl` file line-by-line into `TurnUsage` & `SessionUsage`.
pub fn parse_transcript_jsonl_file(
    path: &Path,
    session_id: &str,
) -> Result<TranscriptUsageSnapshot> {
    let file = File::open(path)?;
    let mut reader = BufReader::new(file);
    let mut snap = parse_transcript_jsonl_reader(&mut reader, session_id)?;
    snap.transcript_path = Some(path.to_string_lossy().into_owned());
    Ok(snap)
}

/// Stream-parse JSONL lines from any [`BufRead`] source without loading the whole file into memory.
pub fn parse_transcript_jsonl_reader<R: BufRead>(
    reader: &mut R,
    session_id: &str,
) -> Result<TranscriptUsageSnapshot> {
    let mut buf = Vec::with_capacity(4096);
    let mut turn_count: u64 = 0;
    let mut total_steps: Option<u64> = None;
    let mut any_turn_seen = false;
    let mut turns: Vec<TurnUsage> = Vec::new();
    let mut current_turn: Option<TurnUsage> = None;
    let mut last_non_empty_turn: Option<TurnUsage> = None;
    let mut latest_ctx: Option<ContextWindowUsage> = None;
    let mut latest_step_cache_read: Option<u64> = None;
    let mut latest_step_prompt_tokens: Option<u64> = None;

    let mut total_uncached: Option<u64> = None;
    let mut total_cache_read: Option<u64> = None;
    let mut total_cache_write: Option<u64> = None;
    let mut total_output: Option<u64> = None;
    let mut total_thinking: Option<u64> = None;
    let mut by_model_map: BTreeMap<String, ModelUsageSubtotal> = BTreeMap::new();

    loop {
        buf.clear();
        let read = read_bounded_line(reader, &mut buf, MAX_TRANSCRIPT_LINE_BYTES)?;
        if read == 0 {
            break;
        }
        if buf.len() > MAX_TRANSCRIPT_LINE_BYTES {
            // Skip oversized line safely without aborting the rest of the transcript.
            continue;
        }
        let Ok(line_str) = std::str::from_utf8(&buf) else {
            continue;
        };
        let trimmed = line_str.trim();
        if trimmed.is_empty() {
            continue;
        }
        let Ok(val) = serde_json::from_str::<Value>(trimmed) else {
            continue;
        };

        if is_user_turn_boundary(&val) {
            if let Some(prev) = current_turn.take() {
                if !prev.is_empty() {
                    last_non_empty_turn = Some(prev.clone());
                }
                turns.push(prev);
            }
            turn_count = turn_count.saturating_add(1);
            any_turn_seen = true;
            current_turn = Some(TurnUsage {
                turn_index: Some(turn_count),
                ..TurnUsage::default()
            });
        }

        if let Some(ctx) = extract_context_window_from_value(&val) {
            latest_ctx = Some(ctx);
        }

        if let Some(sample) = extract_step_usage_from_value(&val) {
            latest_step_cache_read = sample.cache_read_tokens;
            latest_step_prompt_tokens =
                match (sample.uncached_input_tokens, sample.cache_read_tokens) {
                    (Some(u), Some(c)) => Some(u.saturating_add(c)),
                    (Some(u), None) => Some(u),
                    (None, Some(c)) => Some(c),
                    (None, None) => None,
                };
            if let Some(ref mut ctx) = latest_ctx
                && ctx.cached_tokens.is_none()
                && let (Some(used), Some(cached)) = (ctx.used_tokens, sample.cache_read_tokens)
                && cached <= used
            {
                ctx.cached_tokens = Some(cached);
            }
            if !any_turn_seen {
                turn_count = 1;
                any_turn_seen = true;
                current_turn = Some(TurnUsage {
                    turn_index: Some(1),
                    ..TurnUsage::default()
                });
            }
            if let Some(turn_ref) = current_turn.as_mut() {
                turn_ref.add_step(&sample);
                last_non_empty_turn = Some(turn_ref.clone());
            }
            total_steps = Some(total_steps.unwrap_or(0).saturating_add(1));

            total_uncached = add_opt(total_uncached, sample.uncached_input_tokens);
            total_cache_read = add_opt(total_cache_read, sample.cache_read_tokens);
            total_cache_write = add_opt(total_cache_write, sample.cache_write_tokens);
            total_output = add_opt(total_output, sample.output_tokens);
            total_thinking = add_opt(total_thinking, sample.thinking_tokens);

            if let Some(model_name) = sample.model.filter(|m| !m.trim().is_empty()) {
                let entry =
                    by_model_map
                        .entry(model_name.clone())
                        .or_insert_with(|| ModelUsageSubtotal {
                            model: model_name,
                            ..ModelUsageSubtotal::default()
                        });
                entry.uncached_input_tokens =
                    add_opt(entry.uncached_input_tokens, sample.uncached_input_tokens);
                entry.cache_read_tokens =
                    add_opt(entry.cache_read_tokens, sample.cache_read_tokens);
                entry.cache_write_tokens =
                    add_opt(entry.cache_write_tokens, sample.cache_write_tokens);
                entry.output_tokens = add_opt(entry.output_tokens, sample.output_tokens);
                entry.thinking_tokens = add_opt(entry.thinking_tokens, sample.thinking_tokens);
            }
        }
    }

    let final_turn_non_empty = current_turn.as_ref().is_some_and(|t| !t.is_empty());
    let latest_turn = if final_turn_non_empty {
        current_turn.clone()
    } else {
        last_non_empty_turn
    };
    if let Some(last) = current_turn.take() {
        turns.push(last);
    }

    let cache_hit_ratio = compute_cache_hit_ratio(total_uncached, total_cache_read);
    let session_usage = SessionUsage {
        uncached_input_tokens: total_uncached,
        cache_read_tokens: total_cache_read,
        cache_write_tokens: total_cache_write,
        output_tokens: total_output,
        thinking_tokens: total_thinking,
        turn_count: any_turn_seen.then_some(turn_count),
        step_count: total_steps,
        cache_hit_ratio,
        by_model: by_model_map.into_values().collect(),
        turns,
    };

    Ok(TranscriptUsageSnapshot {
        session_id: session_id.to_string(),
        transcript_path: None,
        context_window: latest_ctx,
        turn_usage: latest_turn,
        session_usage,
        latest_step_cache_read_tokens: latest_step_cache_read,
        latest_step_prompt_tokens,
    })
}

fn read_bounded_line<R: BufRead>(
    reader: &mut R,
    buf: &mut Vec<u8>,
    max_bytes: usize,
) -> std::io::Result<usize> {
    let mut total = 0usize;
    loop {
        let available = reader.fill_buf()?;
        if available.is_empty() {
            return Ok(total);
        }
        if let Some(nl_pos) = available.iter().position(|&b| b == b'\n') {
            let chunk = &available[..=nl_pos];
            if buf.len() <= max_bytes {
                let take = chunk.len().min((max_bytes + 1).saturating_sub(buf.len()));
                buf.extend_from_slice(&chunk[..take]);
            }
            let consumed = nl_pos + 1;
            reader.consume(consumed);
            total = total.saturating_add(consumed);
            return Ok(total);
        } else {
            let len = available.len();
            if buf.len() <= max_bytes {
                let take = len.min((max_bytes + 1).saturating_sub(buf.len()));
                buf.extend_from_slice(&available[..take]);
            }
            reader.consume(len);
            total = total.saturating_add(len);
        }
    }
}

fn is_user_turn_boundary(val: &Value) -> bool {
    let entry_type = val
        .get("type")
        .or_else(|| val.get("event"))
        .or_else(|| val.get("kind"))
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_ascii_lowercase();
    if matches!(
        entry_type.as_str(),
        "user" | "user_input" | "user_message" | "user_prompt" | "prompt" | "turn_start"
    ) {
        return true;
    }

    let source = val
        .get("source")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_ascii_lowercase();
    if source == "user_explicit" {
        return true;
    }

    let role = val
        .get("role")
        .or_else(|| val.get("message").and_then(|m| m.get("role")))
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_ascii_lowercase();
    if role == "user" {
        // Ignore pure tool_result feedback messages so a single multi-tool prompt stays one turn.
        let has_tool_result = val
            .get("tool_call_id")
            .or_else(|| val.get("toolResult"))
            .is_some()
            || val
                .get("content")
                .and_then(Value::as_array)
                .is_some_and(|arr| {
                    !arr.is_empty()
                        && arr.iter().all(|c| {
                            c.get("type").and_then(Value::as_str) == Some("tool_result")
                                || c.get("functionResponse").is_some()
                        })
                });
        return !has_tool_result;
    }
    false
}

/// Extract instantaneous context window metrics (`used_tokens`, `max_tokens`, `fill_ratio`,
/// optional `cached_tokens`, and optional official `token_groups` breakdown if reported by ACP).
pub fn extract_context_window_from_value(val: &Value) -> Option<ContextWindowUsage> {
    let ctx_obj = val
        .get("context_window")
        .or_else(|| val.get("contextWindow"))
        .or_else(|| {
            let is_usage_update =
                val.get("sessionUpdate").and_then(Value::as_str) == Some("usage_update");
            is_usage_update.then_some(val)
        })?;

    let used = get_u64_any(ctx_obj, &["used_tokens", "usedTokens", "used"]);
    let max = get_u64_any(
        ctx_obj,
        &[
            "max_tokens",
            "maxTokens",
            "size",
            "window_size",
            "context_limit",
        ],
    );
    let cached = get_u64_any(
        ctx_obj,
        &[
            "cached_tokens",
            "cachedTokens",
            "cache_read_tokens",
            "cacheReadTokens",
            "cachedReadTokens",
        ],
    );
    let (token_groups, breakdown_total_tokens) = extract_token_breakdown_from_value(ctx_obj);

    let mut ctx = ContextWindowUsage::from_counts(used, max);
    ctx.cached_tokens = cached;
    ctx.token_groups = token_groups;
    ctx.breakdown_total_tokens = breakdown_total_tokens;
    if ctx.is_empty() { None } else { Some(ctx) }
}

/// Extract official cumulative turn usage from `agy` ACP `usage_update._meta.antigravity.turnUsage`.
/// Note: this payload is ALREADY cumulative across steps within the current turn (do not `add_step`).
pub fn extract_turn_usage_from_acp_meta(val: &Value) -> Option<StepTokenSample> {
    let ag = val.get("_meta").and_then(|m| m.get("antigravity"))?;
    let tu = ag.get("turnUsage").or_else(|| ag.get("turn_usage"))?;
    parse_usage_object(val, tu)
}

fn normalize_token_group_type(raw: Option<&Value>) -> String {
    if let Some(s) = raw
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let u = s.to_ascii_uppercase();
        return if u.contains("SYSTEM_PROMPT") || u == "1" {
            "SYSTEM_PROMPT"
        } else if u.contains("MCP_TOOLS") || u == "4" {
            "MCP_TOOLS"
        } else if u.contains("TOOLS") || u == "2" {
            "TOOLS"
        } else if u.contains("RULES") || u == "3" {
            "RULES"
        } else if u.contains("SKILLS") || u == "5" {
            "SKILLS"
        } else if u.contains("SUBAGENTS") || u == "6" {
            "SUBAGENTS"
        } else if u.contains("CHAT_MESSAGES") || u == "7" {
            "CHAT_MESSAGES"
        } else if u.contains("WORKFLOWS") || u == "8" {
            "WORKFLOWS"
        } else if u.contains("PLUGINS") || u == "9" {
            "PLUGINS"
        } else if u.contains("FLOWS") || u == "10" {
            "FLOWS"
        } else {
            "OTHER"
        }
        .to_string();
    }
    match raw.and_then(Value::as_u64) {
        Some(1) => "SYSTEM_PROMPT",
        Some(2) => "TOOLS",
        Some(3) => "RULES",
        Some(4) => "MCP_TOOLS",
        Some(5) => "SKILLS",
        Some(6) => "SUBAGENTS",
        Some(7) => "CHAT_MESSAGES",
        Some(8) => "WORKFLOWS",
        Some(9) => "PLUGINS",
        Some(10) => "FLOWS",
        _ => "OTHER",
    }
    .to_string()
}

fn collect_token_children(arr: &[Value], prefix: &str, out: &mut Vec<ContextTokenChild>) {
    for elem in arr {
        let Some(obj) = elem.as_object() else {
            continue;
        };
        let name = obj
            .get("name")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("");
        let full_name = if !prefix.is_empty() && !name.is_empty() {
            format!("{prefix} / {name}")
        } else if !name.is_empty() {
            name.to_string()
        } else {
            prefix.to_string()
        };
        let num = get_u64_any(elem, &["num_tokens", "numTokens"]).unwrap_or(0);
        if let Some(sub) = obj.get("children").and_then(Value::as_array)
            && !sub.is_empty()
        {
            let before = out.len();
            collect_token_children(sub, &full_name, out);
            if out.len() == before && num > 0 && !full_name.is_empty() {
                out.push(ContextTokenChild {
                    name: full_name,
                    num_tokens: num,
                });
            }
        } else if num > 0 && !full_name.is_empty() {
            out.push(ContextTokenChild {
                name: full_name,
                num_tokens: num,
            });
        }
    }
}

fn extract_token_breakdown_from_value(val: &Value) -> (Vec<ContextTokenGroup>, Option<u64>) {
    let ag_meta = val.get("_meta").and_then(|m| m.get("antigravity"));
    let breakdown_obj = val
        .get("token_breakdown")
        .or_else(|| val.get("tokenBreakdown"))
        .or_else(|| {
            ag_meta.and_then(|a| {
                a.get("token_breakdown")
                    .or_else(|| a.get("tokenBreakdown"))
                    .or_else(|| {
                        a.get("contextWindowMetadata")
                            .and_then(|c| c.get("tokenBreakdown"))
                    })
            })
        });

    let groups_arr = breakdown_obj
        .and_then(|b| b.get("groups"))
        .and_then(Value::as_array)
        .or_else(|| val.get("token_groups").and_then(Value::as_array))
        .or_else(|| val.get("tokenGroups").and_then(Value::as_array))
        .or_else(|| {
            ag_meta.and_then(|a| {
                a.get("token_groups")
                    .or_else(|| a.get("tokenGroups"))
                    .and_then(Value::as_array)
            })
        });

    let Some(arr) = groups_arr else {
        return (Vec::new(), None);
    };

    let mut groups = Vec::new();
    for elem in arr {
        if !elem.is_object() {
            continue;
        }
        let group_type = normalize_token_group_type(elem.get("type"));
        let raw_name = get_str_any(elem, &["name"]).unwrap_or_default();
        let num = get_u64_any(elem, &["num_tokens", "numTokens"]).unwrap_or(0);
        let mut children = Vec::new();
        if let Some(ch_arr) = elem.get("children").and_then(Value::as_array) {
            collect_token_children(ch_arr, "", &mut children);
        }
        let effective_tokens = if num > 0 {
            num
        } else {
            children.iter().map(|c| c.num_tokens).sum()
        };
        if effective_tokens == 0 {
            continue;
        }
        let label = match group_type.as_str() {
            "CHAT_MESSAGES" => "对话消息".to_string(),
            "SYSTEM_PROMPT" => "系统提示词".to_string(),
            "TOOLS" => "内置工具".to_string(),
            "MCP_TOOLS" => "MCP 工具".to_string(),
            "RULES" => "规则".to_string(),
            "SKILLS" => "技能".to_string(),
            "PLUGINS" => "插件".to_string(),
            "SUBAGENTS" => "子代理".to_string(),
            "WORKFLOWS" => "工作流".to_string(),
            "FLOWS" => "流程".to_string(),
            _ => {
                if raw_name.is_empty() {
                    "其他".to_string()
                } else {
                    raw_name
                }
            }
        };
        groups.push(ContextTokenGroup {
            group_type,
            name: label,
            num_tokens: effective_tokens,
            source: get_str_any(elem, &["source"]),
            children,
        });
    }
    groups.sort_by_key(|a| std::cmp::Reverse(a.num_tokens));
    let reported_total = breakdown_obj
        .and_then(|b| get_u64_any(b, &["total_tokens", "totalTokens"]))
        .or_else(|| {
            let sum: u64 = groups.iter().map(|g| g.num_tokens).sum();
            (sum > 0).then_some(sum)
        });
    (groups, reported_total)
}

/// Extract per-step token usage from an ACP notification/result or transcript JSONL line.
/// Strictly preserves missing fields as `None` (NEVER fabricates `0`).
pub fn extract_step_usage_from_value(val: &Value) -> Option<StepTokenSample> {
    let usage_obj = val
        .get("usage")
        .or_else(|| val.get("usageMetadata"))
        .or_else(|| val.get("usage_metadata"))
        .or_else(|| val.get("tokenUsage"))
        .or_else(|| val.get("token_usage"))
        .or_else(|| val.get("turn_usage"))
        .or_else(|| {
            val.get("response")
                .and_then(|r| r.get("usageMetadata").or_else(|| r.get("usage")))
        })
        .or_else(|| {
            val.get("result")
                .and_then(|r| r.get("usage").or_else(|| r.get("usageMetadata")))
        })
        .or_else(|| val.get("metrics").and_then(|m| m.get("usage")))
        .or_else(|| {
            // Direct ACP `usage_update` or native `agy 1.5.25+` `PLANNER_RESPONSE` JSONL entry
            // whose token metrics (`input_tokens`, `cache_read_tokens`, `output_tokens`, etc.)
            // sit directly at the top level of the JSON object.
            let is_usage_update =
                val.get("sessionUpdate").and_then(Value::as_str) == Some("usage_update");
            let has_top_level_tokens = val.get("input_tokens").is_some()
                || val.get("uncached_input_tokens").is_some()
                || val.get("cache_read_tokens").is_some()
                || val.get("cache_write_tokens").is_some()
                || val.get("output_tokens").is_some()
                || val.get("thinking_tokens").is_some()
                || val.get("thought_tokens").is_some()
                || val.get("thoughtTokens").is_some()
                || val.get("promptTokenCount").is_some()
                || val.get("candidatesTokenCount").is_some();
            (is_usage_update || has_top_level_tokens).then_some(val)
        })?;

    parse_usage_object(val, usage_obj)
}

fn parse_usage_object(val: &Value, usage_obj: &Value) -> Option<StepTokenSample> {
    let model = get_str_any(
        val,
        &[
            "model",
            "modelVersion",
            "model_version",
            "modelName",
            "model_name",
        ],
    )
    .or_else(|| {
        val.get("response").and_then(|r| {
            get_str_any(
                r,
                &[
                    "model",
                    "modelVersion",
                    "model_version",
                    "modelName",
                    "model_name",
                ],
            )
        })
    })
    .or_else(|| {
        val.get("metadata").and_then(|m| {
            get_str_any(
                m,
                &[
                    "model",
                    "modelVersion",
                    "model_version",
                    "modelName",
                    "model_name",
                ],
            )
        })
    })
    .or_else(|| {
        get_str_any(
            usage_obj,
            &[
                "model",
                "modelVersion",
                "model_version",
                "modelName",
                "model_name",
            ],
        )
    });

    let cache_read = get_u64_any(
        usage_obj,
        &[
            "cache_read_tokens",
            "cacheReadTokens",
            "cached_read_tokens",
            "cachedReadTokens",
            "cache_read_input_tokens",
            "cacheReadInputTokens",
            "cachedContentTokenCount",
            "cached_content_token_count",
            "cached_tokens",
            "cachedTokens",
        ],
    );

    let cache_write = get_u64_any(
        usage_obj,
        &[
            "cache_write_tokens",
            "cacheWriteTokens",
            "cached_write_tokens",
            "cachedWriteTokens",
            "cache_creation_input_tokens",
            "cacheCreationInputTokens",
            "cache_write_input_tokens",
        ],
    );

    let explicit_uncached = get_u64_any(
        usage_obj,
        &[
            "uncached_input_tokens",
            "uncachedInputTokens",
            "input_tokens",
            "inputTokens",
        ],
    );
    let gemini_prompt_total = get_u64_any(
        usage_obj,
        &["promptTokenCount", "prompt_token_count", "prompt_tokens"],
    );
    let uncached_input = match (explicit_uncached, gemini_prompt_total, cache_read) {
        (Some(u), _, _) => Some(u),
        (None, Some(prompt_total), Some(cached)) => Some(prompt_total.saturating_sub(cached)),
        (None, Some(prompt_total), None) => Some(prompt_total),
        (None, None, _) => None,
    };

    let output = get_u64_any(
        usage_obj,
        &[
            "output_tokens",
            "outputTokens",
            "candidatesTokenCount",
            "candidates_token_count",
            "completion_tokens",
            "completionTokens",
        ],
    );

    let thinking = get_u64_any(
        usage_obj,
        &[
            "thinking_tokens",
            "thinkingTokens",
            "thoughtsTokenCount",
            "thoughts_token_count",
            "reasoning_tokens",
            "reasoningTokens",
            "thought_tokens",
            "thoughtTokens",
        ],
    );

    let sample = StepTokenSample {
        model,
        uncached_input_tokens: uncached_input,
        cache_read_tokens: cache_read,
        cache_write_tokens: cache_write,
        output_tokens: output,
        thinking_tokens: thinking,
    };
    sample.has_any_metric().then_some(sample)
}

fn get_u64_any(obj: &Value, keys: &[&str]) -> Option<u64> {
    for key in keys {
        if let Some(v) = obj.get(*key).and_then(Value::as_u64) {
            return Some(v);
        }
    }
    None
}

fn get_str_any(obj: &Value, keys: &[&str]) -> Option<String> {
    for key in keys {
        if let Some(s) = obj
            .get(*key)
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            return Some(s.to_string());
        }
    }
    None
}

fn add_opt(acc: Option<u64>, next: Option<u64>) -> Option<u64> {
    match (acc, next) {
        (None, None) => None,
        (Some(a), None) => Some(a),
        (None, Some(b)) => Some(b),
        (Some(a), Some(b)) => Some(a.saturating_add(b)),
    }
}

pub fn compute_cache_hit_ratio(
    uncached_input: Option<u64>,
    cache_read: Option<u64>,
) -> Option<f64> {
    let read = cache_read?;
    let uncached = uncached_input.unwrap_or(0);
    let denom = uncached.saturating_add(read);
    if denom == 0 {
        return None;
    }
    Some((read as f64 / denom as f64).clamp(0.0, 1.0))
}

/// Returns `false` for placeholder timestamps earlier than year 2000 (e.g., `1970-01-01T00:00:00Z`).
pub fn is_valid_reset_timestamp(iso: &str) -> bool {
    let trimmed = iso.trim();
    if trimmed.len() < 4 {
        return false;
    }
    let Ok(year) = trimmed[..4].parse::<i32>() else {
        return false;
    };
    year >= 2000
}

/// Recursively strip pre-2000 `reset_time` / `resetTime` values from `agy usage --json` payloads.
pub fn sanitize_quota_json(val: &mut Value) {
    match val {
        Value::Object(map) => {
            for (k, v) in map.iter_mut() {
                if matches!(k.as_str(), "reset_time" | "resetTime")
                    && let Some(s) = v.as_str()
                    && !is_valid_reset_timestamp(s)
                {
                    *v = Value::Null;
                    continue;
                }
                sanitize_quota_json(v);
            }
        }
        Value::Array(items) => {
            for item in items {
                sanitize_quota_json(item);
            }
        }
        _ => {}
    }
}

/// Result returned by [`QuotaCache::query`].
#[derive(Debug, Clone)]
pub struct QuotaQueryOutput {
    pub ok: bool,
    pub payload: Value,
}

#[derive(Debug, Clone)]
struct CachedQuotaEntry {
    fetched_at: Instant,
    fetched_at_ms: u64,
    payload: Value,
}

#[derive(Default)]
struct QuotaCacheInner {
    cached: Option<CachedQuotaEntry>,
    in_flight: Option<Arc<Notify>>,
    last_in_flight_result: Option<QuotaQueryOutput>,
}

/// Compliant daemon-side quota cache for `agy usage --json`:
/// - 90 s in-memory TTL cache (AGENTS.md §4: 60–120 s)
/// - Concurrent single-flight coalescing
/// - 10 s debounce on manual refreshes
/// - Automatic skip in `GEMINI_API_KEY` mode (exit code 2 / env detection)
/// - Strips `< 2000` reset timestamps (`1970-01-01T00:00:00Z`)
pub struct QuotaCache {
    ttl: Duration,
    debounce: Duration,
    state: Mutex<QuotaCacheInner>,
}

impl Default for QuotaCache {
    fn default() -> Self {
        Self::new(QUOTA_CACHE_TTL, QUOTA_MANUAL_DEBOUNCE)
    }
}

impl QuotaCache {
    pub fn new(ttl: Duration, debounce: Duration) -> Self {
        Self {
            ttl,
            debounce,
            state: Mutex::new(QuotaCacheInner::default()),
        }
    }

    /// Query official account quota via `agy usage --json` with TTL, debounce, and single-flight.
    pub async fn query(&self, cfg: &ServeConfig, force_refresh: bool) -> QuotaQueryOutput {
        if cfg.is_gemini_api_key_mode() {
            return QuotaQueryOutput {
                ok: true,
                payload: json!({
                    "supported": false,
                    "auth_mode": "gemini_api_key",
                    "description": "当前为 GEMINI_API_KEY 认证模式，无官方订阅额度池。",
                    "groups": [],
                    "cached": false,
                    "debounced": false,
                    "fetched_at_ms": unix_now_ms()
                }),
            };
        }

        self.query_with(force_refresh, || run_agy_usage_json(cfg))
            .await
    }

    /// Core cache + single-flight + debounce orchestrator (injectable fetcher for deterministic tests).
    pub async fn query_with<F, Fut>(&self, force_refresh: bool, fetcher: F) -> QuotaQueryOutput
    where
        F: FnOnce() -> Fut,
        Fut: Future<Output = Result<AgyUsageExecOutcome>>,
    {
        loop {
            let wait_notify: Option<Arc<Notify>> = {
                let mut guard = self.state.lock().expect("quota cache mutex poisoned");
                if let Some(entry) = &guard.cached {
                    let age = entry.fetched_at.elapsed();
                    if !force_refresh && age < self.ttl {
                        return QuotaQueryOutput {
                            ok: true,
                            payload: annotate_cache_meta(
                                &entry.payload,
                                true,
                                false,
                                entry.fetched_at_ms,
                            ),
                        };
                    }
                    if force_refresh && age < self.debounce {
                        return QuotaQueryOutput {
                            ok: true,
                            payload: annotate_cache_meta(
                                &entry.payload,
                                true,
                                true,
                                entry.fetched_at_ms,
                            ),
                        };
                    }
                }

                if let Some(notify) = &guard.in_flight {
                    Some(Arc::clone(notify))
                } else {
                    guard.in_flight = Some(Arc::new(Notify::new()));
                    None
                }
            };

            if let Some(notify) = wait_notify {
                notify.notified().await;
                let guard = self.state.lock().expect("quota cache mutex poisoned");
                if let Some(res) = &guard.last_in_flight_result {
                    return res.clone();
                }
                continue;
            }

            // We own the single-flight slot.
            let fetched = fetcher().await;
            let now_instant = Instant::now();
            let now_ms = unix_now_ms();

            let output = match fetched {
                Ok(AgyUsageExecOutcome::Data(mut data)) => {
                    sanitize_quota_json(&mut data);
                    let mut payload = ensure_object_payload(data);
                    if let Some(obj) = payload.as_object_mut() {
                        obj.insert("supported".to_string(), Value::Bool(true));
                        obj.insert("auth_mode".to_string(), Value::String("oauth".to_string()));
                    }
                    let mut guard = self.state.lock().expect("quota cache mutex poisoned");
                    guard.cached = Some(CachedQuotaEntry {
                        fetched_at: now_instant,
                        fetched_at_ms: now_ms,
                        payload: payload.clone(),
                    });
                    let out = QuotaQueryOutput {
                        ok: true,
                        payload: annotate_cache_meta(&payload, false, false, now_ms),
                    };
                    guard.last_in_flight_result = Some(out.clone());
                    if let Some(notify) = guard.in_flight.take() {
                        notify.notify_waiters();
                    }
                    out
                }
                Ok(AgyUsageExecOutcome::UnsupportedAuthMode { detail }) => {
                    let payload = json!({
                        "supported": false,
                        "auth_mode": "gemini_api_key",
                        "description": if detail.trim().is_empty() {
                            "当前认证模式无官方订阅额度池。".to_string()
                        } else {
                            format!("当前认证模式无官方订阅额度池（{detail}）")
                        },
                        "groups": [],
                        "cached": false,
                        "debounced": false,
                        "fetched_at_ms": now_ms
                    });
                    let mut guard = self.state.lock().expect("quota cache mutex poisoned");
                    guard.cached = Some(CachedQuotaEntry {
                        fetched_at: now_instant,
                        fetched_at_ms: now_ms,
                        payload: payload.clone(),
                    });
                    let out = QuotaQueryOutput { ok: true, payload };
                    guard.last_in_flight_result = Some(out.clone());
                    if let Some(notify) = guard.in_flight.take() {
                        notify.notify_waiters();
                    }
                    out
                }
                Err(err) => {
                    let out = QuotaQueryOutput {
                        ok: false,
                        payload: json!({
                            "error": err.to_string(),
                            "fetched_at_ms": now_ms
                        }),
                    };
                    let mut guard = self.state.lock().expect("quota cache mutex poisoned");
                    guard.last_in_flight_result = Some(out.clone());
                    if let Some(notify) = guard.in_flight.take() {
                        notify.notify_waiters();
                    }
                    out
                }
            };

            return output;
        }
    }
}

fn ensure_object_payload(val: Value) -> Value {
    match val {
        Value::Object(_) => val,
        other => json!({ "raw": other }),
    }
}

fn annotate_cache_meta(base: &Value, cached: bool, debounced: bool, fetched_at_ms: u64) -> Value {
    let mut cloned = base.clone();
    if let Some(obj) = cloned.as_object_mut() {
        obj.insert("cached".to_string(), Value::Bool(cached));
        obj.insert("debounced".to_string(), Value::Bool(debounced));
        obj.insert("fetched_at_ms".to_string(), Value::from(fetched_at_ms));
    }
    cloned
}

/// Per-day token usage bucket for one session, returned by `token_heatmap` for cross-device deduplication.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TokenHeatmapDay {
    pub date_iso: String,
    pub epoch_day: i64,
    pub uncached_input_tokens: Option<u64>,
    pub cache_read_tokens: Option<u64>,
    pub cache_write_tokens: Option<u64>,
    pub output_tokens: Option<u64>,
    pub thinking_tokens: Option<u64>,
    pub turn_count: u64,
    pub step_count: u64,
    pub by_model: Vec<ModelUsageSubtotal>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TokenHeatmapSession {
    pub session_id: String,
    pub days: Vec<TokenHeatmapDay>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct TokenHeatmapPayload {
    pub scanned_sessions: usize,
    pub sessions: Vec<TokenHeatmapSession>,
}

const MIN_HEATMAP_EPOCH_MS: i64 = 946_684_800_000; // 2000-01-01T00:00:00Z

/// Convert days since 1970-01-01 to `YYYY-MM-DD` (Howard Hinnant's civil-from-days algorithm).
fn epoch_day_to_iso(z: i64) -> String {
    let z = z + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64; // [0, 146096]
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365; // [0, 399]
    let y = (yoe as i64) + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100); // [0, 365]
    let mp = (5 * doy + 2) / 153; // [0, 11]
    let d = doy - (153 * mp + 2) / 5 + 1; // [1, 31]
    let m = if mp < 10 { mp + 3 } else { mp - 9 }; // [1, 12]
    let year = y + if m <= 2 { 1 } else { 0 };
    format!("{year:04}-{m:02}-{d:02}")
}

/// Convert civil `(year, month 1..=12, day 1..=31)` to days since 1970-01-01.
fn civil_to_epoch_day(y: i64, m: u32, d: u32) -> Option<i64> {
    if !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    let y = y - if m <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = (y - era * 400) as u64;
    let mp = if m > 2 { m - 3 } else { m + 9 } as u64;
    let doy = (153 * mp + 2) / 5 + (d as u64) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    Some(era * 146_097 + (doe as i64) - 719_468)
}

/// Parse ISO-8601 timestamp string (e.g. `2026-12-29T09:30:12.123Z` or `+09:00`) into UTC epoch ms.
fn parse_iso8601_ms(s: &str) -> Option<i64> {
    let s = s.trim();
    if s.len() < 19 {
        return None;
    }
    let b = s.as_bytes();
    if b.get(4) != Some(&b'-') || b.get(7) != Some(&b'-') {
        return None;
    }
    let year: i64 = s.get(0..4)?.parse().ok()?;
    let month: u32 = s.get(5..7)?.parse().ok()?;
    let day: u32 = s.get(8..10)?.parse().ok()?;
    let hour: i64 = s.get(11..13)?.parse().ok()?;
    let min: i64 = s.get(14..16)?.parse().ok()?;
    let sec: i64 = s.get(17..19)?.parse().ok()?;
    if hour > 23 || min > 59 || sec > 60 {
        return None;
    }
    let epoch_day = civil_to_epoch_day(year, month, day)?;
    let mut rest = s.get(19..).unwrap_or("");
    let mut frac_ms: i64 = 0;
    if let Some(after_dot) = rest.strip_prefix('.') {
        let digits_end = after_dot
            .find(|c: char| !c.is_ascii_digit())
            .unwrap_or(after_dot.len());
        let digits = &after_dot[..digits_end];
        if !digits.is_empty() {
            let ms_str = if digits.len() >= 3 {
                &digits[..3]
            } else {
                digits
            };
            let mut v: i64 = ms_str.parse().unwrap_or(0);
            if digits.len() == 1 {
                v *= 100;
            } else if digits.len() == 2 {
                v *= 10;
            }
            frac_ms = v;
        }
        rest = &after_dot[digits_end..];
    }
    let mut tz_offset_sec: i64 = 0;
    if !rest.is_empty() && !rest.starts_with('Z') && !rest.starts_with('z') {
        let sign = if rest.starts_with('+') {
            1
        } else if rest.starts_with('-') {
            -1
        } else {
            0
        };
        if sign != 0 && rest.len() >= 6 {
            let tz_h: i64 = rest.get(1..3).and_then(|x| x.parse().ok()).unwrap_or(0);
            let tz_m: i64 = rest.get(4..6).and_then(|x| x.parse().ok()).unwrap_or(0);
            tz_offset_sec = sign * (tz_h * 3600 + tz_m * 60);
        }
    }
    let total_sec = epoch_day * 86_400 + hour * 3600 + min * 60 + sec - tz_offset_sec;
    Some(total_sec * 1000 + frac_ms)
}

fn parse_timestamp_value_ms(v: &Value) -> Option<i64> {
    match v {
        Value::Number(n) => {
            let raw = n.as_i64().or_else(|| n.as_f64().map(|f| f as i64))?;
            if raw <= 0 {
                return None;
            }
            let ms = if raw < 10_000_000_000 {
                raw * 1000
            } else {
                raw
            };
            if ms >= MIN_HEATMAP_EPOCH_MS {
                Some(ms)
            } else {
                None
            }
        }
        Value::String(s) => {
            if let Ok(raw) = s.trim().parse::<i64>() {
                let ms = if raw < 10_000_000_000 {
                    raw * 1000
                } else {
                    raw
                };
                if ms >= MIN_HEATMAP_EPOCH_MS {
                    return Some(ms);
                }
            }
            parse_iso8601_ms(s).filter(|&ms| ms >= MIN_HEATMAP_EPOCH_MS)
        }
        Value::Object(map) => {
            if let Some(secs) = map.get("seconds").and_then(|x| x.as_i64()) {
                let ms = secs * 1000;
                if ms >= MIN_HEATMAP_EPOCH_MS {
                    return Some(ms);
                }
            }
            None
        }
        _ => None,
    }
}

fn extract_timestamp_ms_from_value(val: &Value) -> Option<i64> {
    let keys = [
        "timestamp",
        "createdAt",
        "created_at",
        "ts",
        "time",
        "updatedAt",
        "updated_at",
    ];
    for k in keys {
        if let Some(v) = val.get(k)
            && let Some(ms) = parse_timestamp_value_ms(v)
        {
            return Some(ms);
        }
    }
    for container in ["metadata", "meta", "event", "message"] {
        if let Some(sub) = val.get(container) {
            for k in keys {
                if let Some(v) = sub.get(k)
                    && let Some(ms) = parse_timestamp_value_ms(v)
                {
                    return Some(ms);
                }
            }
        }
    }
    None
}

/// Scan all native `transcript_full.jsonl` / `transcript.jsonl` files under `home_dir`
/// (both `antigravity-cli/brain` and `antigravity/brain`, deduplicated by `session_id`)
/// and aggregate per-session daily token buckets in the caller's timezone.
pub fn scan_token_heatmap(
    home_dir: &Path,
    range_days: u32,
    tz_offset_minutes: i32,
) -> TokenHeatmapPayload {
    let roots = [
        home_dir
            .join(".gemini")
            .join("antigravity-cli")
            .join("brain"),
        home_dir.join(".gemini").join("antigravity").join("brain"),
    ];
    let log_names = ["transcript_full.jsonl", "transcript.jsonl"];
    let now_ms = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0);
    let clamped_days = range_days.clamp(7, 730) as i64;
    let cutoff_ms = now_ms - (clamped_days + 2) * 86_400_000;
    let tz_shift_ms = (tz_offset_minutes.clamp(-840, 840) as i64) * 60_000;
    let today_epoch_day = (now_ms + tz_shift_ms).div_euclid(86_400_000);
    let min_epoch_day = today_epoch_day - clamped_days + 1;

    // Deduplicate session_id across CLI and Desktop brain roots by preferring the larger/newer file.
    let mut best_files: BTreeMap<String, (PathBuf, u64, i64)> = BTreeMap::new();
    for root in &roots {
        let Ok(entries) = std::fs::read_dir(root) else {
            continue;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_dir() {
                continue;
            }
            let Some(sid) = path.file_name().and_then(|n| n.to_str()) else {
                continue;
            };
            let sid = sid.trim();
            if sid.is_empty()
                || !sid
                    .chars()
                    .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
            {
                continue;
            }
            let logs_dir = path.join(".system_generated").join("logs");
            for name in &log_names {
                let candidate = logs_dir.join(name);
                if let Ok(meta) = std::fs::metadata(&candidate)
                    && meta.is_file()
                {
                    let size = meta.len();
                    let mtime_ms = meta
                        .modified()
                        .ok()
                        .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                        .map(|d| d.as_millis() as i64)
                        .unwrap_or(0);
                    let replace = match best_files.get(sid) {
                        None => true,
                        Some((_, prev_size, prev_mtime)) => {
                            size > *prev_size || (size == *prev_size && mtime_ms > *prev_mtime)
                        }
                    };
                    if replace {
                        best_files.insert(sid.to_string(), (candidate, size, mtime_ms));
                    }
                    break;
                }
            }
        }
    }

    let mut sessions_out = Vec::new();
    let mut scanned_sessions = 0usize;

    for (session_id, (file_path, _size, mtime_ms)) in best_files {
        if mtime_ms > 0 && mtime_ms < cutoff_ms {
            continue;
        }
        scanned_sessions += 1;
        let Ok(file) = File::open(&file_path) else {
            continue;
        };
        let mut reader = BufReader::new(file);
        let mut buf = Vec::with_capacity(4096);
        let mut last_known_ms: Option<i64> = None;
        let mut turn_open = false;

        struct DayAcc {
            epoch_day: i64,
            uncached: Option<u64>,
            cache_read: Option<u64>,
            cache_write: Option<u64>,
            output: Option<u64>,
            thinking: Option<u64>,
            turn_count: u64,
            step_count: u64,
            by_model: BTreeMap<String, ModelUsageSubtotal>,
        }
        let mut day_map: BTreeMap<i64, DayAcc> = BTreeMap::new();

        loop {
            buf.clear();
            let Ok(read) = read_bounded_line(&mut reader, &mut buf, MAX_TRANSCRIPT_LINE_BYTES)
            else {
                break;
            };
            if read == 0 {
                break;
            }
            if buf.len() > MAX_TRANSCRIPT_LINE_BYTES {
                continue;
            }
            let Ok(line_str) = std::str::from_utf8(&buf) else {
                continue;
            };
            let trimmed = line_str.trim();
            if trimmed.is_empty() {
                continue;
            }
            let may_have_usage = trimmed.contains("tokens")
                || trimmed.contains("Tokens")
                || trimmed.contains("TokenCount")
                || trimmed.contains("\"usage\"")
                || trimmed.contains("\"usageMetadata\"")
                || trimmed.contains("\"usage_metadata\"");
            let may_be_turn = trimmed.contains("USER_EXPLICIT")
                || trimmed.contains("USER_INPUT")
                || trimmed.contains("\"user_message\"")
                || trimmed.contains("\"user_prompt\"")
                || trimmed.contains("\"turn_start\"")
                || trimmed.contains("\"role\":\"user\"")
                || trimmed.contains("\"role\": \"user\"");
            if !may_have_usage && !may_be_turn {
                continue;
            }
            let Ok(val) = serde_json::from_str::<Value>(trimmed) else {
                continue;
            };
            if let Some(ts) = extract_timestamp_ms_from_value(&val) {
                last_known_ms = Some(ts);
            }
            if may_be_turn && is_user_turn_boundary(&val) {
                turn_open = true;
            }
            if !may_have_usage {
                continue;
            }
            let Some(sample) = extract_step_usage_from_value(&val) else {
                continue;
            };
            let effective_ms = last_known_ms.or(if mtime_ms >= MIN_HEATMAP_EPOCH_MS {
                Some(mtime_ms)
            } else {
                None
            });
            let Some(ts_ms) = effective_ms else {
                continue;
            };
            if ts_ms < MIN_HEATMAP_EPOCH_MS {
                continue;
            }
            let epoch_day = (ts_ms + tz_shift_ms).div_euclid(86_400_000);
            if epoch_day < min_epoch_day || epoch_day > today_epoch_day + 1 {
                continue;
            }
            let acc = day_map.entry(epoch_day).or_insert_with(|| DayAcc {
                epoch_day,
                uncached: None,
                cache_read: None,
                cache_write: None,
                output: None,
                thinking: None,
                turn_count: 0,
                step_count: 0,
                by_model: BTreeMap::new(),
            });
            if turn_open || acc.turn_count == 0 {
                acc.turn_count += 1;
            }
            turn_open = false;
            acc.step_count += 1;
            acc.uncached = add_opt(acc.uncached, sample.uncached_input_tokens);
            acc.cache_read = add_opt(acc.cache_read, sample.cache_read_tokens);
            acc.cache_write = add_opt(acc.cache_write, sample.cache_write_tokens);
            acc.output = add_opt(acc.output, sample.output_tokens);
            acc.thinking = add_opt(acc.thinking, sample.thinking_tokens);
            if let Some(model_name) = sample.model.filter(|m| !m.trim().is_empty()) {
                let m =
                    acc.by_model
                        .entry(model_name.clone())
                        .or_insert_with(|| ModelUsageSubtotal {
                            model: model_name,
                            ..ModelUsageSubtotal::default()
                        });
                m.uncached_input_tokens =
                    add_opt(m.uncached_input_tokens, sample.uncached_input_tokens);
                m.cache_read_tokens = add_opt(m.cache_read_tokens, sample.cache_read_tokens);
                m.cache_write_tokens = add_opt(m.cache_write_tokens, sample.cache_write_tokens);
                m.output_tokens = add_opt(m.output_tokens, sample.output_tokens);
                m.thinking_tokens = add_opt(m.thinking_tokens, sample.thinking_tokens);
            }
        }

        if !day_map.is_empty() {
            let days = day_map
                .into_values()
                .map(|acc| TokenHeatmapDay {
                    date_iso: epoch_day_to_iso(acc.epoch_day),
                    epoch_day: acc.epoch_day,
                    uncached_input_tokens: acc.uncached,
                    cache_read_tokens: acc.cache_read,
                    cache_write_tokens: acc.cache_write,
                    output_tokens: acc.output,
                    thinking_tokens: acc.thinking,
                    turn_count: acc.turn_count,
                    step_count: acc.step_count,
                    by_model: acc.by_model.into_values().collect(),
                })
                .collect();
            sessions_out.push(TokenHeatmapSession { session_id, days });
        }
    }

    TokenHeatmapPayload {
        scanned_sessions,
        sessions: sessions_out,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;
    use std::sync::atomic::{AtomicUsize, Ordering};

    #[test]
    fn transcript_parser_separates_turn_and_session_usage_and_preserves_nulls() {
        let sample = concat!(
            r#"{"type":"user_message","text":"turn 1"}"#,
            "\n",
            r#"{"model":"gemini-2.5-pro","usageMetadata":{"promptTokenCount":1000,"cachedContentTokenCount":600,"candidatesTokenCount":200,"thoughtsTokenCount":150}}"#,
            "\n",
            r#"{"model":"gemini-2.5-pro","usageMetadata":{"promptTokenCount":500,"cachedContentTokenCount":300,"candidatesTokenCount":100}}"#,
            "\n",
            r#"{"type":"user_message","text":"turn 2"}"#,
            "\n",
            r#"{"model":"claude-sonnet-4","usage":{"input_tokens":400,"cache_read_input_tokens":1600,"cache_creation_input_tokens":250,"output_tokens":300},"context_window":{"used_tokens":2000,"max_tokens":200000}}"#,
            "\n"
        );

        let mut cursor = Cursor::new(sample.as_bytes());
        let snap = parse_transcript_jsonl_reader(&mut cursor, "sess-1").expect("parse");

        // Context window strictly reflects the instantaneous window, NOT cumulative session total.
        let ctx = snap.context_window.expect("context_window");
        assert_eq!(ctx.used_tokens, Some(2000));
        assert_eq!(ctx.max_tokens, Some(200_000));
        assert!((ctx.fill_ratio.unwrap() - 0.01).abs() < 1e-6);

        // Turn usage reflects ONLY turn 2 (1 step on Claude; thinking_tokens is None, NOT 0).
        let turn = snap.turn_usage.expect("turn_usage");
        assert_eq!(turn.uncached_input_tokens, Some(400));
        assert_eq!(turn.cache_read_tokens, Some(1600));
        assert_eq!(turn.cache_write_tokens, Some(250));
        assert_eq!(turn.output_tokens, Some(300));
        assert_eq!(turn.thinking_tokens, None);
        assert_eq!(turn.step_count, Some(1));

        // Session usage aggregates both turns across both models.
        let sess = &snap.session_usage;
        assert_eq!(sess.turn_count, Some(2));
        // uncached: (1000-600) + (500-300) + 400 = 1000
        assert_eq!(sess.uncached_input_tokens, Some(1000));
        // cache_read: 600 + 300 + 1600 = 2500
        assert_eq!(sess.cache_read_tokens, Some(2500));
        assert_eq!(sess.cache_write_tokens, Some(250));
        assert_eq!(sess.output_tokens, Some(600));
        assert_eq!(sess.thinking_tokens, Some(150));
        // cache_hit_ratio = 2500 / (1000 + 2500)
        assert!((sess.cache_hit_ratio.unwrap() - (2500.0 / 3500.0)).abs() < 1e-6);
        assert_eq!(sess.by_model.len(), 2);
        assert_eq!(sess.by_model[0].model, "claude-sonnet-4");
        assert_eq!(sess.by_model[0].thinking_tokens, None);
        assert_eq!(sess.by_model[1].model, "gemini-2.5-pro");
        assert_eq!(sess.by_model[1].cache_write_tokens, None);
        assert_eq!(sess.by_model[1].thinking_tokens, Some(150));
    }

    #[test]
    fn transcript_parser_handles_real_agy_1_5_29_top_level_planner_response_format() {
        let sample = concat!(
            r#"{"step_index":0,"source":"USER_EXPLICIT","type":"USER_INPUT","status":"DONE","created_at":"2026-12-12T08:24:55Z","content":"hi"}"#,
            "\n",
            r#"{"step_index":1,"source":"MODEL","type":"PLANNER_RESPONSE","status":"DONE","model":"gemini-4-neon-high","input_tokens":9232,"cache_read_tokens":0,"output_tokens":755,"content":"hello"}"#,
            "\n",
            r#"{"step_index":2,"source":"USER_EXPLICIT","type":"USER_INPUT","status":"DONE","content":"list"}"#,
            "\n",
            r#"{"step_index":3,"source":"MODEL","type":"PLANNER_RESPONSE","status":"DONE","model":"gemini-4-hydrogen-low","input_tokens":46644,"cache_read_tokens":0,"output_tokens":415}"#,
            "\n",
            r#"{"step_index":4,"source":"MODEL","type":"GENERIC","status":"DONE","content":"OK"}"#,
            "\n",
            r#"{"step_index":5,"source":"MODEL","type":"PLANNER_RESPONSE","status":"DONE","model":"gemini-4-hydrogen-low","input_tokens":2485,"cache_read_tokens":44595,"output_tokens":188}"#,
            "\n"
        );

        let mut cursor = Cursor::new(sample.as_bytes());
        let snap = parse_transcript_jsonl_reader(&mut cursor, "real-sess").expect("parse");

        let turn = snap.turn_usage.expect("turn_usage");
        assert_eq!(turn.step_count, Some(2));
        assert_eq!(turn.uncached_input_tokens, Some(46644 + 2485));
        assert_eq!(turn.cache_read_tokens, Some(44595));
        assert_eq!(turn.cache_write_tokens, None);
        assert_eq!(turn.output_tokens, Some(415 + 188));
        assert_eq!(turn.thinking_tokens, None);

        let sess = &snap.session_usage;
        assert_eq!(sess.turn_count, Some(2));
        assert_eq!(sess.step_count, Some(3));
        assert_eq!(sess.turns.len(), 2);
        assert_eq!(sess.turns[0].turn_index, Some(1));
        assert_eq!(sess.turns[0].model.as_deref(), Some("gemini-4-neon-high"));
        assert_eq!(sess.turns[0].step_count, Some(1));
        assert_eq!(sess.turns[0].uncached_input_tokens, Some(9232));
        assert_eq!(sess.turns[1].turn_index, Some(2));
        assert_eq!(
            sess.turns[1].model.as_deref(),
            Some("gemini-4-hydrogen-low")
        );
        assert_eq!(sess.turns[1].step_count, Some(2));
        assert_eq!(sess.turns[1].cache_read_tokens, Some(44595));
        assert_eq!(sess.uncached_input_tokens, Some(9232 + 46644 + 2485));
        assert_eq!(sess.cache_read_tokens, Some(44595));
        assert_eq!(sess.cache_write_tokens, None);
        assert_eq!(sess.output_tokens, Some(755 + 415 + 188));
        assert_eq!(sess.thinking_tokens, None);
        assert_eq!(sess.by_model.len(), 2);
        assert_eq!(sess.by_model[0].model, "gemini-4-hydrogen-low");
        assert_eq!(sess.by_model[1].model, "gemini-4-neon-high");
    }

    #[test]
    fn transcript_store_caches_by_path_mtime_size() {
        let dir = std::env::temp_dir().join(format!("agyd-usage-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let logs = dir
            .join(".gemini")
            .join("antigravity-cli")
            .join("brain")
            .join("sess-cache")
            .join(".system_generated")
            .join("logs");
        std::fs::create_dir_all(&logs).unwrap();
        let file = logs.join("transcript_full.jsonl");
        std::fs::write(
            &file,
            "{\"type\":\"user_message\",\"text\":\"hi\"}\n{\"model\":\"gemini-2.5-pro\",\"usage\":{\"input_tokens\":100,\"output_tokens\":50}}\n",
        )
        .unwrap();

        let store = TranscriptUsageStore::new();
        let s1 = store
            .get_session_usage(&dir, "sess-cache")
            .expect("first read");
        assert_eq!(s1.session_usage.output_tokens, Some(50));

        // Second call hits cache with identical result.
        let s2 = store
            .get_session_usage(&dir, "sess-cache")
            .expect("cached read");
        assert_eq!(s1, s2);

        // Appending a second line changes file_size -> invalidates cache cleanly.
        use std::io::Write;
        let mut f = std::fs::OpenOptions::new()
            .append(true)
            .open(&file)
            .unwrap();
        writeln!(
            f,
            "{{\"model\":\"gemini-2.5-pro\",\"usage\":{{\"input_tokens\":200,\"output_tokens\":75}}}}"
        )
        .unwrap();
        drop(f);

        let s3 = store
            .get_session_usage(&dir, "sess-cache")
            .expect("updated read");
        assert_eq!(s3.session_usage.output_tokens, Some(125));
        assert_eq!(s3.turn_usage.unwrap().step_count, Some(2));

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn sanitize_quota_strips_pre_2000_reset_timestamps() {
        let mut val = json!({
            "groups": [{
                "name": "Gemini",
                "buckets": [
                    { "id": "b1", "reset_time": "1970-01-01T00:00:00Z" },
                    { "id": "b2", "reset_time": "1999-12-31T23:59:59Z" },
                    { "id": "b3", "reset_time": "2026-12-13T18:00:00Z" }
                ]
            }]
        });
        sanitize_quota_json(&mut val);
        assert!(val["groups"][0]["buckets"][0]["reset_time"].is_null());
        assert!(val["groups"][0]["buckets"][1]["reset_time"].is_null());
        assert_eq!(
            val["groups"][0]["buckets"][2]["reset_time"],
            "2026-12-13T18:00:00Z"
        );
    }

    #[tokio::test]
    async fn quota_cache_enforces_ttl_single_flight_and_manual_debounce() {
        let cache = Arc::new(QuotaCache::new(
            Duration::from_secs(90),
            Duration::from_secs(10),
        ));
        let calls = Arc::new(AtomicUsize::new(0));

        // 5 concurrent callers share a single underlying fetch (single-flight).
        let mut tasks = Vec::new();
        for _ in 0..5 {
            let c = Arc::clone(&cache);
            let n = Arc::clone(&calls);
            tasks.push(tokio::spawn(async move {
                c.query_with(false, || async move {
                    n.fetch_add(1, Ordering::SeqCst);
                    tokio::time::sleep(Duration::from_millis(30)).await;
                    Ok(AgyUsageExecOutcome::Data(json!({
                        "groups": [{ "name": "Gemini", "buckets": [{ "id": "5h", "reset_time": "1970-01-01T00:00:00Z" }] }]
                    })))
                })
                .await
            }));
        }
        for t in tasks {
            let res = t.await.unwrap();
            assert!(res.ok);
            assert!(res.payload["groups"][0]["buckets"][0]["reset_time"].is_null());
        }
        assert_eq!(calls.load(Ordering::SeqCst), 1);

        // Subsequent non-force query hits TTL cache without invoking fetcher.
        let cached_res = cache
            .query_with(false, || async {
                calls.fetch_add(1, Ordering::SeqCst);
                Ok(AgyUsageExecOutcome::Data(json!({})))
            })
            .await;
        assert_eq!(cached_res.payload["cached"], true);
        assert_eq!(cached_res.payload["debounced"], false);
        assert_eq!(calls.load(Ordering::SeqCst), 1);

        // Immediate force_refresh within 10 s is debounced and returns cached payload.
        let debounced_res = cache
            .query_with(true, || async {
                calls.fetch_add(1, Ordering::SeqCst);
                Ok(AgyUsageExecOutcome::Data(json!({})))
            })
            .await;
        assert_eq!(debounced_res.payload["cached"], true);
        assert_eq!(debounced_res.payload["debounced"], true);
        assert_eq!(calls.load(Ordering::SeqCst), 1);
    }

    #[tokio::test]
    async fn quota_cache_skips_polling_in_gemini_api_key_mode() {
        let mut cfg = crate::config::ServeConfig::resolve(
            crate::config::FileConfig::default(),
            crate::config::ServeArgs::default(),
        );
        cfg.gemini_api_key = Some("AIzaSyFakeKey123456".into());

        let cache = QuotaCache::default();
        let res = cache.query(&cfg, true).await;
        assert!(res.ok);
        assert_eq!(res.payload["supported"], false);
        assert_eq!(res.payload["auth_mode"], "gemini_api_key");
    }

    #[test]
    fn merge_context_window_enriches_official_cached_tokens_and_guards_compaction() {
        let sample = concat!(
            r#"{"step_index":331,"source":"USER_EXPLICIT","type":"USER_INPUT","status":"DONE","content":"hi"}"#,
            "\n",
            r#"{"step_index":333,"source":"MODEL","type":"PLANNER_RESPONSE","status":"DONE","model":"gemini-4-neon-high","input_tokens":429508,"cache_read_tokens":0,"output_tokens":150}"#,
            "\n",
            r#"{"step_index":335,"source":"MODEL","type":"PLANNER_RESPONSE","status":"DONE","model":"gemini-4-neon-high","input_tokens":4793,"cache_read_tokens":429286,"output_tokens":370}"#,
            "\n"
        );
        let mut cursor = Cursor::new(sample.as_bytes());
        let snap = parse_transcript_jsonl_reader(&mut cursor, "s-live").expect("parse");
        assert_eq!(snap.latest_step_cache_read_tokens, Some(429_286));
        assert_eq!(snap.latest_step_prompt_tokens, Some(434_079));

        // Live ACP usage_update reports exact used=434449, size=1048576 without cached_tokens.
        let live_ctx = ContextWindowUsage::from_counts(Some(434_449), Some(1_048_576));
        let merged = snap
            .merge_context_window(Some(live_ctx))
            .expect("merged ctx");
        assert_eq!(merged.used_tokens, Some(434_449));
        assert_eq!(merged.max_tokens, Some(1_048_576));
        assert_eq!(merged.cached_tokens, Some(429_286));

        // After auto-compaction (window shrinks to 120k), stale pre-compaction cache must NOT attach.
        let compacted_ctx = ContextWindowUsage::from_counts(Some(120_000), Some(1_048_576));
        let merged_compacted = snap
            .merge_context_window(Some(compacted_ctx))
            .expect("compacted ctx");
        assert_eq!(merged_compacted.cached_tokens, None);
    }

    #[test]
    fn acp_meta_turn_usage_and_token_breakdown_are_extracted_cleanly() {
        let frame = json!({
            "sessionUpdate": "usage_update",
            "used": 434449,
            "size": 1048576,
            "_meta": {
                "antigravity": {
                    "turnUsage": {
                        "cachedReadTokens": 429286,
                        "cachedWriteTokens": 0,
                        "inputTokens": 434301,
                        "outputTokens": 520,
                        "thoughtTokens": 354,
                        "totalTokens": 864107
                    },
                    "tokenBreakdown": {
                        "totalTokens": 434449,
                        "groups": [
                            { "name": "Chat", "type": "TOKEN_TYPE_CHAT_MESSAGES", "numTokens": 400000 },
                            { "name": "System", "type": "TOKEN_TYPE_SYSTEM_PROMPT", "numTokens": 20000 },
                            {
                                "name": "MCP",
                                "type": "TOKEN_TYPE_MCP_TOOLS",
                                "numTokens": 14449,
                                "children": [
                                    { "name": "agyd", "numTokens": 14449 }
                                ]
                            }
                        ]
                    }
                }
            }
        });

        let ctx = extract_context_window_from_value(&frame).expect("ctx");
        assert_eq!(ctx.used_tokens, Some(434_449));
        assert_eq!(ctx.max_tokens, Some(1_048_576));
        assert_eq!(ctx.token_groups.len(), 3);
        assert_eq!(ctx.token_groups[0].group_type, "CHAT_MESSAGES");
        assert_eq!(ctx.token_groups[0].name, "对话消息");
        assert_eq!(ctx.token_groups[2].children[0].name, "agyd");
        assert_eq!(ctx.breakdown_total_tokens, Some(434_449));

        let meta_turn = extract_turn_usage_from_acp_meta(&frame).expect("meta turn");
        assert_eq!(meta_turn.uncached_input_tokens, Some(434_301));
        assert_eq!(meta_turn.cache_read_tokens, Some(429_286));
        assert_eq!(meta_turn.cache_write_tokens, Some(0));
        assert_eq!(meta_turn.output_tokens, Some(520));
        assert_eq!(meta_turn.thinking_tokens, Some(354));

        let transcript_turn = TurnUsage {
            turn_index: Some(26),
            model: Some("gemini-4-neon-high".into()),
            uncached_input_tokens: Some(434_301),
            cache_read_tokens: Some(429_286),
            cache_write_tokens: None,
            output_tokens: Some(520),
            thinking_tokens: None,
            step_count: Some(2),
        };
        let live_turn = TurnUsage {
            turn_index: None,
            model: None,
            uncached_input_tokens: meta_turn.uncached_input_tokens,
            cache_read_tokens: meta_turn.cache_read_tokens,
            cache_write_tokens: meta_turn.cache_write_tokens,
            output_tokens: meta_turn.output_tokens,
            thinking_tokens: meta_turn.thinking_tokens,
            step_count: Some(2),
        };
        let reconciled = merge_turn_usage(Some(transcript_turn), Some(live_turn)).expect("merged");
        assert_eq!(reconciled.turn_index, Some(26));
        assert_eq!(reconciled.model.as_deref(), Some("gemini-4-neon-high"));
        assert_eq!(reconciled.thinking_tokens, Some(354));
        assert_eq!(reconciled.cache_write_tokens, Some(0));
    }
}
