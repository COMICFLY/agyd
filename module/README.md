# `module/` — Optional Root Boot Autostart Module Template

This directory provides an **optional** Magisk / KernelSU / APatch module template to auto-start `agyd serve` after device boot.

## Notes

- **Optional**: The `agyd` Android client can also start and stop `agyd serve` on demand via `libsu` without flashing this module.
- **Opt-In (Fail-Closed)**: `service.sh` only starts `agyd serve` when `/data/adb/agyd/autostart.enabled` exists.
- **No Closed-Source Binaries**: This module **never** bundles or downloads closed-source `agy` automatically. Users must supply unmodified official `agy` (`>= 1.5.25`) separately.
- **Permissions**: `/data/local/tmp/agyd/run` is provisioned with mode `0711` for `mcp.sock` (`SO_PEERCRED` verified by `agyd serve`), keeping `/data/adb` untouched at `0700`.
