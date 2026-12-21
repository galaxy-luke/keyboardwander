#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
BUILD=/tmp/keyboard_wander_core_host

cmake -S "$ROOT/core-engine" -B "$BUILD" -G Ninja \
  -DCMAKE_C_COMPILER=clang \
  -DCMAKE_CXX_COMPILER=clang++ \
  -DCMAKE_BUILD_TYPE=Release \
  -DKEYBOARD_WANDER_BUILD_TESTS=ON \
  -DKEYBOARD_WANDER_ENABLE_OPENCC=ON

cmake --build "$BUILD" -j"$(nproc)"

echo ""
echo "=== Gate 4 (Native Symbol Audit on libkeyboard_wander_core.a) ==="
BANNED_SYMS=$(nm -u "$BUILD/libkeyboard_wander_core.a" 2>/dev/null | grep -E ' (socket|connect|getaddrinfo|sendto|recvfrom|SSL_|curl_)' || true)
if [ -n "$BANNED_SYMS" ]; then
  echo "FAIL: Found banned network symbols in libkeyboard_wander_core.a:"
  echo "$BANNED_SYMS"
  exit 1
fi
echo "PASS: 0 banned POSIX network/TLS symbols in libkeyboard_wander_core.a"

echo ""
echo "=== Repo Hygiene & License Sync Gate ==="
if command -v python3 >/dev/null 2>&1; then
  python3 "$ROOT/scripts/verify_repo_hygiene.py"
fi

echo ""
echo "=== Unit Regression Suite (test_keyboard_wander_core) ==="
"$BUILD/test_keyboard_wander_core" "$ROOT/lexicon-pipeline/out"

echo ""
echo "=== Benchmark v1 (corpus_tw_200.jsonl) ==="
"$BUILD/bench_tw_corpus" \
  "$ROOT/lexicon-pipeline/out/data.txt" \
  "$ROOT/lexicon-pipeline/out/fk_shorthand.fkdict" \
  "$ROOT/lexicon-pipeline/out/fk_symspell_en.fkdict" \
  "$ROOT/core-engine/tests/corpus_tw_200.jsonl" \
  "$ROOT/lexicon-pipeline/out/opencc" \
  "$ROOT/lexicon-pipeline/out/stage0_pc_gate_report.json"

if [ -f "$ROOT/core-engine/tests/corpus_tw_v2.jsonl" ]; then
  echo ""
  echo "=== Benchmark v2 Stratified (corpus_tw_v2.jsonl) ==="
  "$BUILD/bench_tw_corpus" \
    "$ROOT/lexicon-pipeline/out/data.txt" \
    "$ROOT/lexicon-pipeline/out/fk_shorthand.fkdict" \
    "$ROOT/lexicon-pipeline/out/fk_symspell_en.fkdict" \
    "$ROOT/core-engine/tests/corpus_tw_v2.jsonl" \
    "$ROOT/lexicon-pipeline/out/opencc" \
    "$ROOT/lexicon-pipeline/out/stage0_pc_gate_report_v2.json" \
    --v2-baseline
fi
