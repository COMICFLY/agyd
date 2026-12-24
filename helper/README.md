# `helper/` — Phase 2 `app_process` Helper (Placeholder)

> **Status**: Reserved for **Phase 2** implementation. Not built or required in Phase 1.

## Planned Design

- **Pure Java project** with **zero `kotlin-stdlib` and zero coroutine dependencies** to keep DEX footprint minimal and startup instantaneous.
- Compiled via `d8` into `helper.dex` and launched as a resident helper via Android's `app_process`.
- Provides fast, low-overhead on-device UI inspection, screenshot capture, and input injection compared to spawning CLI binaries per call.
- **Mandatory Fallback**: Any reflection initialization failure, incompatible Android framework API, or unexpected `app_process` exit **must** transparently fall back to the Phase 1 CLI executor inside `agyd serve` without breaking active turns.
