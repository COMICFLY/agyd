# Contributing to `agyd`

Thank you for your interest in contributing to `agyd`. Before opening an issue or pull request, please review this document and the architectural hard constraints in the repository.

---

## Explicitly Rejected Contributions (Hard Red Lines)

To keep `agyd` legally compliant, maintainable, and secure, pull requests or feature requests involving any of the following **will be closed without merge**:

1. **OAuth Token Extraction or Authentication Bypass**
   - Extracting, exporting, sniffing, or decrypting official `agy` OAuth tokens/credentials, or bypassing official login flows.
2. **Binary Patching, Repackaging, or Bundling of `agy`**
   - Patching, reverse-engineering, hooking, injecting into, mirroring, hosting, or bundling the closed-source official `agy` binary. Users must always obtain unmodified official `agy` (`>= 1.5.25`) directly from official releases or an existing local path.
3. **Reverse-Proxy / Generic HTTP Model API Gateways**
   - Turning `agyd` or `agy` into an OpenAI/Anthropic/Gemini-compatible HTTP proxy, API relay, or third-party model gateway.
4. **Multi-Account Pools, Rotation, Sharing, or Commercial Wrappers**
   - Multi-account switching pools, concurrent account rotation, credential sharing, quota-bypass tricks, or license/key-card billing wrappers.
5. **Weakening Security Boundaries**
   - Running `agy` as UID 0 instead of dropping privileges (`setgroups(0, null)` -> `setresgid` -> `setresuid` in a single `pre_exec` closure);
   - Passing the WebSocket Bearer Token via command-line arguments or weakening `runtime.json` permissions (`0o600`), atomic rename, constant-time token comparison, or `Origin` verification;
   - Removing or bypassing `SO_PEERCRED` UID allowlist validation on `mcp.sock`;
   - Introducing shell string concatenation (`sh -c "..."`) instead of explicit argument arrays (`Command::new(bin).args(...)`);
   - Weakening Fail-Closed approval gates for high-risk apps (banking/payment apps, password managers, Magisk/KernelSU/APatch) or destructive commands (`rm -rf /`, `dd of=/dev/block`, `mkfs`, `pm uninstall`, `reboot`);
   - Enabling `acp_wire.log` by default or logging secrets/tokens.
6. **Rootless / PRoot / Shizuku Compatibility Layers**
   - `agyd` is intentionally designed exclusively for **Rooted `arm64-v8a` Android 12+** devices. PRs adding PRoot containers, rootless shims, or Shizuku execution backends are out of scope.

---

## Licensing & Dependency Rules

- Main repository code is licensed under **`GPL-3.0-only`**. By submitting a PR, you agree to license your code contributions accordingly.
- Contributions under `protocol/` are licensed under **`MIT`**.
- Do **not** introduce incompatible licenses (such as `GPL-2.0-only` or non-OSI `NC` / non-commercial clauses).
- Any reused Apache-2.0 or MIT code/libraries must be recorded in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
- Never commit signing files (`key.properties`, `*.jks`, `*.keystore`), personal configs, local tokens, or unredacted `acp_wire.log` captures.

---

## Development Checklist

Before opening a pull request:

1. Keep changes tightly scoped to the current milestone or issue.
2. Verify dependency versions exist before updating `Cargo.toml` or Gradle files.
3. Run local checks:
   ```sh
   just check
   ```
4. Clearly note what was tested locally and what requires verification on a rooted physical Android device.
