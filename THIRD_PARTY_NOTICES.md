# Third-Party Notices

This project incorporates or depends on third-party open-source software licensed under GPL-3.0-compatible permissive licenses (primarily Apache-2.0 and MIT).

> **Compliance Policy**: Incompatible licenses (such as `GPL-2.0-only` or non-OSI `NC` / non-commercial clauses) are strictly prohibited. Whenever new third-party dependencies or adapted code snippets are added, their license details must be recorded here.

---

## Android Application (`app/`) — Core Direct Dependencies

| Component | Upstream Repository | License | Usage |
| :--- | :--- | :--- | :--- |
| `libsu` | `topjohnwu/libsu` | Apache-2.0 | Root shell lifecycle & privileged daemon control |
| `miuix` (`miuix-ui`, `miuix-glass`, `miuix-blur`, `miuix-preference`, `miuix-icons-symbol`, `miuix-nav`) | `compose-miuix-ui/miuix` | Apache-2.0 | Primary Jetpack Compose UI design system |
| `AndroidLiquidGlass` | `Kyant0/AndroidLiquidGlass` | Apache-2.0 | Selective foreground liquid glass backdrop controls |
| `Coil 3` (`coil-compose`) | `coil-kt/coil` | Apache-2.0 | Screenshot thumbnail decoding and Compose image loading |
| `OkHttp` | `square/okhttp` | Apache-2.0 | Loopback WebSocket client, Remote Control RPC, and verified official downloads |
| `kotlinx.serialization` (`kotlinx-serialization-json`) | `Kotlin/kotlinx.serialization` | Apache-2.0 | Protocol & JSON deserialization |
| AndroidX & Jetpack Compose (`DataStore`, `Browser`, `Activity`) | `androidx/androidx` | Apache-2.0 | Android UI framework, DataStore, Custom Tabs, Lifecycle |
| Kotlin Standard Library & Coroutines | `JetBrains/kotlin`, `Kotlin/kotlinx.coroutines` | Apache-2.0 | Language runtime and `StateFlow` concurrency |

---

## Rust Daemon (`daemon/`) — Core Direct Dependencies

| Crate | License | Usage |
| :--- | :--- | :--- |
| `anyhow` | MIT OR Apache-2.0 | Application error handling |
| `base64` | MIT OR Apache-2.0 | Binary/image payload encoding |
| `clap` | MIT OR Apache-2.0 | CLI argument and subcommand parsing |
| `futures-util` | MIT OR Apache-2.0 | Async stream/sink utilities for WebSocket I/O |
| `image` | MIT OR Apache-2.0 | PNG/JPEG screenshot decoding and compression |
| `libc` | MIT OR Apache-2.0 | POSIX syscalls (`setgroups`, `setresgid`, `setresuid`, `SO_PEERCRED`, signals) |
| `quick-xml` | MIT | Fast Android UI hierarchy XML parsing |
| `serde` | MIT OR Apache-2.0 | Serialization framework |
| `serde_json` | MIT OR Apache-2.0 | JSON & `RawValue` tolerant JSON-RPC decoding |
| `thiserror` | MIT OR Apache-2.0 | Structured domain error types |
| `tokio` | MIT | Async runtime, process, UDS, and TCP I/O |
| `tokio-tungstenite` | MIT | Localhost WebSocket transport |
| `tracing` | MIT | Structured diagnostics and instrumentation |
| `tracing-subscriber` | MIT | Log filtering and formatting |

*(Transitive dependency license audit should be regenerated via `cargo-about` / `cargo-deny` and Gradle license report prior to the first public release.)*

---

## Non-Bundled External Software

- **Antigravity CLI (`agy`)**: Closed-source proprietary software by Google LLC. **Not** bundled, mirrored, or redistributed by `agyd`. Users obtain unmodified `agy` (`>= 1.5.25`) independently under Google's official terms.
