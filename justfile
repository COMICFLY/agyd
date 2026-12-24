# agyd Monorepo task runner (https://github.com/casey/just)

set shell := ["sh", "-cu"]
set windows-shell := ["powershell.exe", "-NoLogo", "-Command"]

target := "aarch64-unknown-linux-musl"
daemon_manifest := "daemon/Cargo.toml"
daemon_bin := "daemon/target/" + target + "/release/agyd"
adb := env_var_or_default("ADB", "adb")
remote_tmp := "/data/local/tmp/agyd"
remote_bin := "/data/adb/agyd/bin/agyd"

# List available recipes
default:
    @just --list

# Cross-compile static aarch64 musl agyd binary using cargo-zigbuild
build-daemon:
    cargo zigbuild --manifest-path {{daemon_manifest}} --release --target {{target}}

# Push compiled agyd binary to a connected rooted Android device via adb
push-daemon: build-daemon
    {{adb}} push {{daemon_bin}} {{remote_tmp}}
    {{adb}} shell su -c "mkdir -p /data/adb/agyd/bin && mv {{remote_tmp}} {{remote_bin}} && chmod 0755 {{remote_bin}}"

# Build Android APK (Phase 1+ once app/ Gradle project is initialized)
[working-directory: 'app']
build-apk:
    ./gradlew assembleDebug

# Run static checks across workspace components
check:
    cargo check --manifest-path {{daemon_manifest}} --all-targets
    cargo fmt --manifest-path {{daemon_manifest}} --all -- --check
    cargo clippy --manifest-path {{daemon_manifest}} --all-targets -- -D warnings
