#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "${ROOT_DIR}/third_party"

clone_pinned() {
  local name="$1"
  local url="$2"
  local commit="$3"
  local dest="${ROOT_DIR}/third_party/${name}"
  if [ -d "${dest}/.git" ]; then
    echo "[skip] third_party/${name} already exists"
    return
  fi
  echo "[clone] ${name} @ ${commit}"
  git clone --depth 1 "${url}" "${dest}"
  git -C "${dest}" fetch --depth 1 origin "${commit}"
  git -C "${dest}" checkout "${commit}"
}

clone_pinned "McBopomofo" "https://github.com/openvanilla/McBopomofo.git" "be42b296b2c1b1b88af8d5cc16592ea4b02a35c7"
clone_pinned "OpenCC"     "https://github.com/BYVoid/OpenCC.git"          "85cd9bb77114a9457f16e9cfddc2cb2cce7d96d9"
clone_pinned "libsodium"  "https://github.com/jedisct1/libsodium.git"     "b31e16007ab367999aa20228e6e47bb069dd0693"
clone_pinned "BLAKE3"     "https://github.com/BLAKE3-team/BLAKE3.git"     "3d2992d47ca48a023da9f20dd458d1dadc3ab895"
clone_pinned "liboqs"     "https://github.com/open-quantum-safe/liboqs.git" "53cad902c0e2b9104de2497c0cf2c86d1f6a2b83"
echo "Done."
