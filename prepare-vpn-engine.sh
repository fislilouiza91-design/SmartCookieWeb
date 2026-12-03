#!/usr/bin/env bash
set -euo pipefail
ENGINE_DIR="$(cd "$(dirname "$0")" && pwd)/vpnLib"
ENGINE_REPO="https://github.com/hoang-rio/vpnLib.git"
ENGINE_TAG="v0.7.62"
if [ ! -d "$ENGINE_DIR/.git" ]; then
  git clone --filter=blob:none "$ENGINE_REPO" "$ENGINE_DIR"
fi
git -C "$ENGINE_DIR" fetch --depth 1 origin "refs/tags/$ENGINE_TAG:refs/tags/$ENGINE_TAG"
git -C "$ENGINE_DIR" checkout --detach "refs/tags/$ENGINE_TAG"
