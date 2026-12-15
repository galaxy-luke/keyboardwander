#!/usr/bin/env bash
set -euo pipefail

ROOT=/mnt/d/My_Projects/FongKey
BUILD=/tmp/fengkey_core_host

cmake -S "$ROOT/core-engine" -B "$BUILD" -G Ninja \
  -DCMAKE_C_COMPILER=clang \
  -DCMAKE_CXX_COMPILER=clang++ \
  -DCMAKE_BUILD_TYPE=Release \
  -DFENGKEY_BUILD_TESTS=ON \
  -DFENGKEY_ENABLE_OPENCC=ON

cmake --build "$BUILD" -j"$(nproc)"

echo ""
echo "=== Gate 4 (Native Symbol Audit on libfengkey_core.a) ==="
BANNED_SYMS=$(nm -u "$BUILD/libfengkey_core.a" 2>/dev/null | grep -E ' (socket|connect|getaddrinfo|sendto|recvfrom|SSL_|curl_)' || true)
if [ -n "$BANNED_SYMS" ]; then
  echo "FAIL: Found banned network symbols in libfengkey_core.a:"
  echo "$BANNED_SYMS"
  exit 1
fi
echo "PASS: 0 banned POSIX network/TLS symbols in libfengkey_core.a"

echo ""
echo "=== Unit Regression Suite (test_fengkey_core) ==="
"$BUILD/test_fengkey_core" "$ROOT/lexicon-pipeline/out"

echo ""
"$BUILD/bench_tw_corpus" \
  "$ROOT/lexicon-pipeline/out/data.txt" \
  "$ROOT/lexicon-pipeline/out/fk_shorthand.fkdict" \
  "$ROOT/lexicon-pipeline/out/fk_symspell_en.fkdict" \
  "$ROOT/core-engine/tests/corpus_tw_200.jsonl" \
  "$ROOT/lexicon-pipeline/out/opencc" \
  "$ROOT/lexicon-pipeline/out/stage0_pc_gate_report.json"
