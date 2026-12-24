# Security Policy

## Reporting a Vulnerability

**Please do NOT report security vulnerabilities through public GitHub issues or discussions.**

Instead, use **GitHub Private Vulnerability Reporting**:

- Report privately at: `https://github.com/COMICFLY/agyd/security/advisories/new`

When reporting, please include:
- Affected component (`daemon/`, `app/`, `helper/`, `protocol/`, or `module/`) and version/commit;
- Android API level, kernel version, architecture, and Root manager;
- Clear reproduction steps or proof of concept (with all personal secrets redacted);
- Impact assessment (e.g., privilege escalation, local IPC bypass, command injection, token leak).

---

## UID 0 Security Boundary & Architecture

Because `agyd serve` operates as **UID 0 (root)** on Android, the project enforces strict defense-in-depth boundaries:

1. **Privilege Separation for `agy`**
   - `agyd serve` runs as UID 0 only to manage daemon lifecycle, isolated IPC, and supervised device actions.
   - `agy acp --stdio` **must always run unprivileged**: by default as `shell` (UID 2000), or as the dynamically `stat`-resolved owner UID/GID when using a Termux directory (never hardcoded).
   - Privilege dropping in Rust happens inside a single `pre_exec` closure in exact order: `setgroups(0, null)` -> `setresgid` -> `setresuid`, without mixing `CommandExt::uid` / `gid`.

2. **SELinux-Aware Dual-Channel IPC**
   - **`agyd mcp` <-> `agyd serve`**: Unix domain socket at `/data/local/tmp/agyd/run/mcp.sock` by default (configurable; parent directory `0o711`, keeping `/data/adb` at `0o700` for root hiding), authenticated via kernel `SO_PEERCRED` against an explicit UID allowlist (UID 0 and the dropped target UID only).
   - **`app` <-> `agyd serve`**: Loopback WebSocket bound to `127.0.0.1:0` authenticated with a 256-bit random Bearer Token from `/dev/urandom`.
     - Tokens are **never** passed via command-line arguments.
     - Connection metadata (`{ port, token, pid, daemon_protocol_version }`) is written to `/data/user/0/<package>/files/.runtime.json.tmp` with mode `0o600`, `chown`-ed to the App UID/GID, and atomically `rename`-d to `runtime.json` in the same directory.
     - WebSocket handshakes enforce constant-time Bearer Token verification and `Origin` validation.

3. **Process & Environment Isolation**
   - `TMPDIR` must never overlap with session `work_dir` (startup fails closed if they overlap).
   - `agy` launches with `env_clear()`, injecting only `HOME`, `TMPDIR`, `LANG=C.UTF-8`, minimal `PATH` (optional `extra_path` + `/system/bin:/system/xbin`, **never** forwarding Termux `LD_LIBRARY_PATH`), optional proxy variables, and mandatory `NO_PROXY=127.0.0.1,localhost`.

4. **Fail-Closed Execution & High-Risk Interception**
   - All OS commands are invoked via explicit argument arrays (`Command::new(bin).args(...)`); shell string concatenation is forbidden.
   - High-risk target packages (banking/payment apps, password managers, Magisk/KernelSU/APatch) and destructive shell commands (e.g., `rm -rf /`, `dd of=/dev/block`, `mkfs`, `pm uninstall`, `reboot`) are always paused in `agyd serve` for explicit human approval regardless of auto-approve settings. Timeouts or cancellations default to **deny**.

---

## Log Sanitization Requirements

Before attaching logs to any vulnerability report or bug report, you **must** sanitize them:

- `acp_wire.log` is **disabled by default**. If enabled via developer mode, it is written to `TMPDIR` with mode `0o600` and may contain full prompts, tool outputs, file contents, and screenshots.
- Always strip or redact:
  - WebSocket Bearer Tokens and any contents of `runtime.json`;
  - OAuth tokens, API keys (`GEMINI_API_KEY`), cookies, or proxy credentials;
  - Personal file paths, package secrets, banking/password UI dumps, and base64 screenshot payloads.
- Never commit `acp_wire.log`, `runtime.json`, `key.properties`, or `*.keystore` / `*.jks` files to version control.
