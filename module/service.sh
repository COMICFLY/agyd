#!/system/bin/sh
# Optional late_start service script for Magisk / KernelSU / APatch.
# Starts `agyd serve` after boot only when explicitly opted-in.

AGYD_DIR="/data/adb/agyd"
AGYD_BIN="${AGYD_DIR}/bin/agyd"
AGYD_PID_RUN="${AGYD_DIR}/run"
AGYD_MCP_RUN="/data/local/tmp/agyd/run"
AUTOSTART_FLAG="${AGYD_DIR}/autostart.enabled"

# Wait until Android finishes booting (bounded wait)
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 60 ]; do
  sleep 2
  i=$((i + 1))
done

# Fail-Closed: do not start unless user explicitly enabled boot autostart
if [ ! -f "$AUTOSTART_FLAG" ]; then
  exit 0
fi

if [ ! -x "$AGYD_BIN" ]; then
  exit 0
fi

mkdir -p "$AGYD_PID_RUN" "$AGYD_MCP_RUN"
chmod 0700 "$AGYD_PID_RUN"
chmod 0711 /data/local/tmp/agyd "$AGYD_MCP_RUN"

# Avoid duplicate daemon instances; never pass tokens via CLI arguments
if pidof agyd >/dev/null 2>&1; then
  exit 0
fi

exec "$AGYD_BIN" serve </dev/null >/dev/null 2>&1 &
