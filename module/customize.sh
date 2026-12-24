#!/system/bin/sh
# Optional Magisk / KernelSU / APatch installer hook for agyd_boot

SKIPUNZIP=0

ARCH_ABI="$(getprop ro.product.cpu.abi)"
case "$ARCH_ABI" in
  arm64-v8a)
    ui_print "- Verified architecture: $ARCH_ABI"
    ;;
  *)
    abort "! Unsupported ABI '$ARCH_ABI'. agyd supports arm64-v8a only."
    ;;
esac

mkdir -p /data/adb/agyd/bin /data/adb/agyd/run /data/local/tmp/agyd/run
chmod 0755 /data/adb/agyd /data/adb/agyd/bin
chmod 0700 /data/adb/agyd/run
chmod 0711 /data/local/tmp/agyd /data/local/tmp/agyd/run

if [ -f "$MODPATH/bin/agyd" ]; then
  ui_print "- Installing agyd daemon binary to /data/adb/agyd/bin/agyd"
  cp "$MODPATH/bin/agyd" /data/adb/agyd/bin/agyd
  chmod 0755 /data/adb/agyd/bin/agyd
fi

ui_print "- Note: Official unmodified 'agy' (>= 1.5.25) is NOT bundled."
ui_print "- Enable boot autostart inside the agyd app or by creating /data/adb/agyd/autostart.enabled"
