#!/usr/bin/env python3
"""
Compiles a compact zero-copy FKDICT01 Bigram table (kind = 6, 0 KB private dirty RAM).

Sources (100% permissive commercial-safe only):
  1. --tsv <file>: Tab-separated `prev\tcur\tchat_delta\tformal_delta` (MIT/CC0/CC-BY corpus only)
  2. --from-mit-assoc <associated-phrases-v2.txt>: Mines clean MIT McBopomofo prefix->suffix
     transitions without introducing any CC-BY-SA, CC-BY-ND, or GPL data.

Binary layout (FKDICT01 header + sorted NgramEdge array):
  NgramEdge = <QQhhI (24 bytes): prev_hash, cur_hash, chat_x100, formal_x100, flags=0
"""

from __future__ import annotations

import argparse
import hashlib
import pathlib
import struct
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from fkdict_kinds import FKDICT_KIND_NGRAM

HEADER_FMT = "<8s12I8s"
EDGE_FMT = "<QQhhI"
assert struct.calcsize(HEADER_FMT) == 64
assert struct.calcsize(EDGE_FMT) == 24


def fnv1a_64(data: bytes) -> int:
    h = 0xCBF29CE484222325
    for b in data:
        h ^= b
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def clamp_i16(v: float) -> int:
    x = int(round(v * 100.0))
    return max(-32768, min(32767, x))


def load_tsv_edges(path: pathlib.Path, edges: dict[tuple[int, int], tuple[int, int]]) -> int:
    count = 0
    overwritten = 0
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 3:
            continue
        prev_tok, cur_tok = parts[0].strip(), parts[1].strip()
        if not prev_tok or not cur_tok:
            continue
        chat_d = float(parts[2])
        formal_d = float(parts[3]) if len(parts) >= 4 else chat_d
        key = (fnv1a_64(prev_tok.encode("utf-8")), fnv1a_64(cur_tok.encode("utf-8")))
        if key in edges:
            overwritten += 1
        edges[key] = (clamp_i16(chat_d), clamp_i16(formal_d))
        count += 1
    if overwritten:
        print(f"[warn] {path}: overwrote {overwritten} duplicate bigram edge(s)")
    return count


def load_mit_assoc_edges(
    path: pathlib.Path,
    edges: dict[tuple[int, int], tuple[int, int]],
    min_score: float = -4.5,
    max_edges: int = 12000,
) -> int:
    """Derives gentle bigram priors strictly from MIT McBopomofo associated-phrases-v2.txt."""
    candidates: list[tuple[float, str, str]] = []
    for raw in path.read_text(encoding="utf-8").splitlines():
        if not raw or raw.startswith("#") or "_punctuation" in raw:
            continue
        parts = raw.split()
        if len(parts) < 2:
            continue
        try:
            score = float(parts[-1])
        except ValueError:
            continue
        if score < min_score:
            continue
        segs = parts[0].split("-")
        # Expect "<char>-<reading>-<char>-<reading>" pairs (even count >= 4)
        if len(segs) < 4 or len(segs) % 2 != 0:
            continue
        words = segs[0::2]
        if len(words) < 2 or any(not w or len(w) > 4 for w in words):
            continue
        # Only take adjacent single-token boundaries from MIT phrase table
        if len(words) == 2:
            candidates.append((score, words[0], words[1]))
    candidates.sort(key=lambda t: t[0], reverse=True)
    added = 0
    for score, prev_tok, cur_tok in candidates:
        if added >= max_edges:
            break
        key = (fnv1a_64(prev_tok.encode("utf-8")), fnv1a_64(cur_tok.encode("utf-8")))
        if key in edges:
            continue
        # Gentle prior scaled into [0.15, 0.80] log-score points so unigram strong phrases still win.
        bonus = max(0.15, min(0.80, 0.80 + score * 0.12))
        q = clamp_i16(bonus)
        edges[key] = (q, q)
        added += 1
    return added


def build_ngram_bytes(edges: dict[tuple[int, int], tuple[int, int]]) -> bytes:
    if not edges:
        raise ValueError("Ngram table must contain at least one edge")
    sorted_items = sorted(edges.items(), key=lambda kv: kv[0])
    payload = bytearray()
    for (ph, ch), (chat_q, formal_q) in sorted_items:
        payload.extend(struct.pack(EDGE_FMT, ph, ch, chat_q, formal_q, 0))
    payload_sha256_8 = hashlib.sha256(payload).digest()[:8]
    header = struct.pack(
        HEADER_FMT,
        b"FKDICT01",
        1,                   # format_version
        4,                   # min_abi_version (v4 introduces NgramTable)
        FKDICT_KIND_NGRAM,
        0,                   # flags
        64,                  # table0_offset
        len(sorted_items),   # table0_count
        0, 0,
        0, 0,
        64 + len(payload),   # strpool_offset (empty)
        0,                   # strpool_size
        payload_sha256_8,
    )
    return header + bytes(payload)


def main() -> None:
    parser = argparse.ArgumentParser(description="Build FKDICT01 NgramTable (kind=6)")
    parser.add_argument("--tsv", type=pathlib.Path, action="append", default=[])
    parser.add_argument("--from-mit-assoc", type=pathlib.Path, default=None)
    parser.add_argument("--max-edges", type=int, default=12000)
    parser.add_argument("output_fkdict", type=pathlib.Path)
    args = parser.parse_args()

    edges: dict[tuple[int, int], tuple[int, int]] = {}
    if args.from_mit_assoc:
        n = load_mit_assoc_edges(args.from_mit_assoc, edges, max_edges=args.max_edges)
        print(f"Loaded {n} MIT assoc bigram priors")
    for tsv in args.tsv:
        n = load_tsv_edges(tsv, edges)
        print(f"Loaded {n} edges from {tsv}")

    blob = build_ngram_bytes(edges)
    args.output_fkdict.parent.mkdir(parents=True, exist_ok=True)
    args.output_fkdict.write_bytes(blob)
    print(f"Wrote {len(blob)} bytes (ngram, {len(edges)} unique edges) -> {args.output_fkdict}")


if __name__ == "__main__":
    main()
