#!/system/bin/sh
# Clean up module runtime artifacts on module removal.
# Does NOT remove user's official `agy` binary or session history.

rm -f /data/local/tmp/agyd/run/mcp.sock
rm -f /data/adb/agyd/run/agyd.pid
rm -f /data/adb/agyd/autostart.enabled
