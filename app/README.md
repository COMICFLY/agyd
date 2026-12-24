# `app/` — Android Native Client (Skeleton)

Phase 1 native Android client for `agyd` (business implementation deferred to the next stage).

## Planned Architecture

- **Language & UI**: Kotlin + Jetpack Compose (`minSdk 31`, `targetSdk 36`, `arm64-v8a` only).
- **State & DI**: Lightweight MVI unidirectional data flow + `StateFlow` with manual `AppContainer` dependency injection (**no Hilt, no Room**).
- **Design System**:
  - `compose-miuix-ui/miuix` (`miuix-ui`, `miuix-glass`, `miuix-blur`, `miuix-preference`, `miuix-icons-symbol`, `miuix-nav`).
  - Selective `Kyant0/AndroidLiquidGlass` Backdrop for foreground controls (bottom input capsule, floating approval bar) only.
  - Strict rule: never stack two background blur layers in the same region, and never apply real-time refraction shaders to long list items or collapsible cards.
- **Single Source of Truth**: Chat history and usage analytics come strictly from `agyd serve` event streams and native `agy` `session/list` + `transcript_full.jsonl`. `DataStore` stores preferences, glass tier, proxy settings, `work_dir`, and risk-control policies only.
- **IPC**: Connects to `agyd serve` over loopback WebSocket (`127.0.0.1:<port>`) using the credentials atomically provisioned in `runtime.json` (`0o600`).
