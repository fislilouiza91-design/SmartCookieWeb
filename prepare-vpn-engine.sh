#!/usr/bin/env bash
set -euo pipefail
ENGINE_DIR="$(cd "$(dirname "$0")" && pwd)/vpnLib"
ENGINE_REPO="https://github.com/hoang-rio/vpnLib.git"
ENGINE_COMMIT="c168f05d9fcc9fb6f78a398ad2825e83899ac20"
if [ ! -d "$ENGINE_DIR/.git" ]; then
  git clone --filter=blob:none "$ENGINE_REPO" "$ENGINE_DIR"
fi
git -C "$ENGINE_DIR" fetch --depth 1 origin "$ENGINE_COMMIT"
git -C "$ENGINE_DIR" checkout --detach "$ENGINE_COMMIT"
