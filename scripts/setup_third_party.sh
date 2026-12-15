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

clone_pinned "McBopomofo" "https://github.com/openvanilla/McBopomofo.git" "f7e5c1c27daf02139879eea891d902d8b647d8b0"
clone_pinned "OpenCC"     "https://github.com/BYVoid/OpenCC.git"          "4a864b33bb70ebd3254a05e332e8a8c64d3895b5"
clone_pinned "libsodium"  "https://github.com/jedisct1/libsodium.git"     "9511c982fb1d046470a8b42aa36556cdb7da15de"
clone_pinned "BLAKE3"     "https://github.com/BLAKE3-team/BLAKE3.git"     "81f772a4cd70dc0325047a6a737d2f6f4b92180e"
clone_pinned "liboqs"     "https://github.com/open-quantum-safe/liboqs.git" "f4b96220e4bd208895172acc4fedb5a191d9f5b1"
echo "Done."
