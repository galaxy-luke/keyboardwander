#!/usr/bin/env bash
set -euo pipefail

BUILD_DIR=/tmp/keyboard_wander_opencc_host
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR=$ROOT/lexicon-pipeline/out/opencc
mkdir -p "$BUILD_DIR" "$OUT_DIR"

cmake -S $ROOT/third_party/OpenCC -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_C_COMPILER=clang \
  -DCMAKE_CXX_COMPILER=clang++ \
  -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=OFF \
  -DBUILD_DOCUMENTATION=OFF \
  -DENABLE_GTEST=OFF \
  -DENABLE_BENCHMARK=OFF \
  -DBUILD_PYTHON=OFF

cmake --build "$BUILD_DIR" --target opencc_dict Dictionaries -j"$(nproc)"
cp "$BUILD_DIR"/data/*.ocd2 "$OUT_DIR/"
cp $ROOT/third_party/OpenCC/data/config/*.json "$OUT_DIR/"
ls -lh "$OUT_DIR"/*.ocd2
echo "OPENCC_DICTS_TOTAL=$(du -sh "$OUT_DIR" | cut -f1)"
