#!/usr/bin/env bash
set -euo pipefail
ENGINE_DIR="$(cd "$(dirname "$0")" && pwd)/vpnLib"
ENGINE_REPO="https://github.com/hoang-rio/vpnLib.git"
ENGINE_COMMIT="c168f05d9fcc9fb6f78a398ad2825e83899ac20"
if [ ! -d "$ENGINE_DIR/.git" ]; then
  git clone --filter=blob:none "$ENGINE_REPO" "$ENGINE_DIR"
fi
git -C "$ENGINE_DIR" fetch origin main
git -C "$ENGINE_DIR" checkout --detach "$ENGINE_COMMIT"

# Disable upstream debug-only StrictMode penaltyDeath in the embedded application.
APP_SOURCE="$ENGINE_DIR/src/main/java/de/blinkt/openvpn/core/ICSOpenVPNApplication.java"
if [ -f "$APP_SOURCE" ]; then
  sed -i '/enableStrictModes();/s/^[[:space:]]*/            \/\/ /' "$APP_SOURCE"
fi
