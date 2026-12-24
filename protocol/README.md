# `protocol/` — IPC & MCP Schemas

This directory is independently licensed under the **MIT License** ([`LICENSE`](LICENSE)).

## Files

- [`daemon-ws.schema.json`](daemon-ws.schema.json): Loopback WebSocket protocol between `app/` and `agyd serve` (v1 handshake with `daemon_protocol_version`, `runtime.json` contract, `active_turn` state, monotonic `seq` replay, Fail-Closed approval request/response, emergency stop escalation, and separated `context_window` / `turn_usage` / `session_usage` telemetry).
- [`mcp-tools.schema.json`](mcp-tools.schema.json): Phase 1 schema for the 7 on-device Android MCP tools exposed by `agyd mcp --sock <path>` over `mcp.sock` (default `/data/local/tmp/agyd/run/mcp.sock`):
  1. `screen_capture`
  2. `ui_tree`
  3. `input_action`
  4. `input_unicode`
  5. `app_control`
  6. `read_notifications`
  7. `root_shell`

## Conventions

- All JSON-RPC / ACP decoders in `daemon/` must remain schema-tolerant and preserve optional raw payloads via `Option<Box<RawValue>>` with `#[serde(default)]`.
- Unreported usage metrics must remain `null` (rendered as `—` in UI) and must never be coerced to `0`.
