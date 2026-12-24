pub mod frame;
pub mod proc;

use serde_json::value::RawValue;

/// Build a JSON-RPC 2.0 `initialize` request for `agy acp --stdio`.
pub fn build_initialize_request_json(id: u64) -> String {
    serde_json::json!({
        "jsonrpc": "2.0",
        "id": id,
        "method": "initialize",
        "params": {
            "protocolVersion": 1,
            "clientCapabilities": {},
            "clientInfo": {
                "name": "agyd",
                "version": env!("CARGO_PKG_VERSION")
            }
        }
    })
    .to_string()
}

/// Build a JSON-RPC 2.0 `session/new` request for `agy acp --stdio`.
///
/// Compliance: `mcpServers` is strictly empty (`[]`); MCP servers are configured statically
/// via `mcp_config.json`, never injected dynamically at runtime.
pub fn build_session_new_request_json(id: u64, cwd: &str) -> String {
    serde_json::json!({
        "jsonrpc": "2.0",
        "id": id,
        "method": "session/new",
        "params": {
            "cwd": cwd,
            "mcpServers": []
        }
    })
    .to_string()
}

/// Build a JSON-RPC 2.0 `session/list` request for `agy acp --stdio`.
pub fn build_session_list_request_json(id: u64) -> String {
    serde_json::json!({
        "jsonrpc": "2.0",
        "id": id,
        "method": "session/list",
        "params": {}
    })
    .to_string()
}

/// Build a JSON-RPC 2.0 `session/load` request for `agy acp --stdio`.
pub fn build_session_load_request_json(id: u64, session_id: &str, cwd: &str) -> String {
    serde_json::json!({
        "jsonrpc": "2.0",
        "id": id,
        "method": "session/load",
        "params": {
            "sessionId": session_id,
            "cwd": cwd,
            "mcpServers": []
        }
    })
    .to_string()
}

/// Build a JSON-RPC 2.0 `session/prompt` request for `agy acp --stdio`.
pub fn build_session_prompt_request_json(id: u64, session_id: &str, text: &str) -> String {
    serde_json::json!({
        "jsonrpc": "2.0",
        "id": id,
        "method": "session/prompt",
        "params": {
            "sessionId": session_id,
            "prompt": [
                {
                    "type": "text",
                    "text": text
                }
            ]
        }
    })
    .to_string()
}

/// Build a JSON-RPC 2.0 `session/cancel` notification for `agy acp --stdio`.
pub fn build_session_cancel_json(session_id: &str) -> String {
    serde_json::json!({
        "jsonrpc": "2.0",
        "method": "session/cancel",
        "params": {
            "sessionId": session_id
        }
    })
    .to_string()
}

/// Build a JSON-RPC 2.0 `session/set_config_option` request (e.g. switching `model` or `thought_level`).
pub fn build_session_set_config_json(
    id: u64,
    session_id: &str,
    config_id: &str,
    value: &str,
) -> String {
    serde_json::json!({
        "jsonrpc": "2.0",
        "id": id,
        "method": "session/set_config_option",
        "params": {
            "sessionId": session_id,
            "configId": config_id,
            "value": value
        }
    })
    .to_string()
}

/// Build a JSON-RPC 2.0 response replying to `agy`'s `session/request_permission` ServerRequest.
///
/// Per ACP, any explicit option chosen by the user (`allow_once`, `allow_always`, `reject_once`,
/// `reject_always`, or a structured question choice) is returned with `outcome = "selected"` and
/// that exact `optionId`. Only cancellation/timeout without an explicit option uses `"cancelled"`.
pub fn build_permission_response_json(
    request_id: &RawValue,
    approved: bool,
    outcome_label: &str,
    option_id: Option<&str>,
) -> String {
    let result = if let Some(selected_id) = option_id.filter(|s| !s.trim().is_empty()) {
        serde_json::json!({
            "outcome": {
                "outcome": "selected",
                "optionId": selected_id
            },
            "approved": approved,
            "reason": outcome_label
        })
    } else if approved {
        serde_json::json!({
            "outcome": {
                "outcome": "selected",
                "optionId": "allow_once"
            },
            "approved": true,
            "reason": outcome_label
        })
    } else {
        serde_json::json!({
            "outcome": {
                "outcome": "cancelled"
            },
            "approved": false,
            "reason": outcome_label
        })
    };

    serde_json::json!({
        "jsonrpc": "2.0",
        "id": request_id,
        "result": result
    })
    .to_string()
}
