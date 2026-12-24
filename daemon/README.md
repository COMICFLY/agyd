# `daemon/` — `agyd` Rust Daemon

Static single-binary Rust (`edition = "2024"`) daemon targeting `aarch64-unknown-linux-musl` (`+crt-static` via `cargo-zigbuild`).

## Subcommands

- `agyd serve`: Resident UID 0 daemon managing the privilege-dropped `agy acp --stdio` child process, `/data/local/tmp/agyd/run/mcp.sock` (`SO_PEERCRED`), loopback WebSocket (`127.0.0.1:0` + 256-bit Bearer Token), Fail-Closed risk approvals, and usage/quota caching.
- `agyd mcp`: Stdio MCP bridge connecting to `agyd serve` over `mcp.sock` (default `/data/local/tmp/agyd/run/mcp.sock`).
- `agyd attach`: Optional stdio pipe attachment for local diagnostics.

## Build Commands

```sh
# Local host type-check
cargo check --all-targets

# Static aarch64 Android musl release build (requires rustup target + cargo-zigbuild + zig)
rustup target add aarch64-unknown-linux-musl
cargo zigbuild --release --target aarch64-unknown-linux-musl
```
