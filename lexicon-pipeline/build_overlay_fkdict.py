#!/usr/bin/env python3
"""
Compiles declarative JSON entries into a zero-copy FKDICT01 binary overlay:
  - kind = 4: TopicPack  (optional domain vocabulary / phrase boosts)
  - kind = 5: DictPatch  (declarative typo/ranking hotfix: boost, block, protect_top1)

Input JSON format:
  {
    "kind": "topic_pack" | "dictpatch",
    "entries": [
      {
        "reading": "ㄊㄞˊ-ㄨㄢ",        # Zhuyin reading key (hyphen-separated for multi-char)
        "text": "台灣",
        "action": "boost" | "block" | "protect",
        "score_delta": 2.5,              # Optional float delta (stored as int16 * 100)
        "style": "all" | "chat" | "formal"
      }
    ]
  }
"""

from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import struct
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from fkdict_kinds import FKDICT_KIND_DICT_PATCH, FKDICT_KIND_TOPIC_PACK

HEADER_FMT = "<8s12I8s"
ENTRY_FMT = "<QIHhBBH"
assert struct.calcsize(HEADER_FMT) == 64
assert struct.calcsize(ENTRY_FMT) == 20

ACTION_MAP = {"boost": 0, "add": 0, "block": 1, "protect": 2}
STYLE_MAP = {"all": 0, "balanced": 0, "chat": 1, "formal": 2}
KIND_MAP = {"topic_pack": FKDICT_KIND_TOPIC_PACK, "dictpatch": FKDICT_KIND_DICT_PATCH}


def align64(n: int) -> int:
    return (n + 63) & ~63


def fnv1a_64(data: bytes) -> int:
    h = 0xCBF29CE484222325
    for b in data:
        h ^= b
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def build_overlay_bytes(kind_name: str, entries: list[dict]) -> bytes:
    if kind_name not in KIND_MAP:
        raise ValueError(f"Unsupported kind: {kind_name!r}")
    if not entries:
        raise ValueError("Overlay must contain at least one entry")

    kind_id = KIND_MAP[kind_name]
    strpool = bytearray()
    packed_rows: list[tuple[int, int, int, int, int, int, int]] = []

    for item in entries:
        reading = item["reading"].strip()
        text = item["text"].strip()
        if not reading or not text:
            raise ValueError(f"Empty reading or text in entry: {item!r}")
        action = ACTION_MAP[item.get("action", "boost")]
        style_mask = STYLE_MAP[item.get("style", "all")]
        delta_x100 = int(round(float(item.get("score_delta", 0.0)) * 100.0))
        delta_x100 = max(-32768, min(32767, delta_x100))

        text_bytes = text.encode("utf-8")
        if len(text_bytes) > 65535:
            raise ValueError(f"Text too long: {text!r}")
        text_off = len(strpool)
        strpool.extend(text_bytes)
        key_hash = fnv1a_64(reading.encode("utf-8"))
        packed_rows.append((key_hash, text_off, len(text_bytes), delta_x100, action, style_mask, 0))

    packed_rows.sort(key=lambda r: (r[0], r[4], -r[3]))

    table0_offset = 64
    table0_bytes = bytearray()
    for row in packed_rows:
        table0_bytes.extend(struct.pack(ENTRY_FMT, *row))

    strpool_offset = align64(table0_offset + len(table0_bytes))
    pad_len = strpool_offset - (table0_offset + len(table0_bytes))
    payload = bytes(table0_bytes) + (b"\x00" * pad_len) + bytes(strpool)
    payload_sha256_8 = hashlib.sha256(payload).digest()[:8]

    header = struct.pack(
        HEADER_FMT,
        b"FKDICT01",
        1,              # format_version
        3,              # min_abi_version (v3 introduces overlay mounting)
        kind_id,
        0,              # flags
        table0_offset,
        len(packed_rows),
        0, 0,           # table1 unused
        0, 0,           # table2 unused
        strpool_offset,
        len(strpool),
        payload_sha256_8,
    )
    return header + payload


def main() -> None:
    parser = argparse.ArgumentParser(description="Build FKDICT01 TopicPack/DictPatch binary")
    parser.add_argument("input_json", type=pathlib.Path)
    parser.add_argument("output_fkdict", type=pathlib.Path)
    args = parser.parse_args()

    spec = json.loads(args.input_json.read_text(encoding="utf-8"))
    blob = build_overlay_bytes(spec["kind"], spec["entries"])
    args.output_fkdict.parent.mkdir(parents=True, exist_ok=True)
    args.output_fkdict.write_bytes(blob)
    print(f"Wrote {len(blob)} bytes ({spec['kind']}, {len(spec['entries'])} entries) -> {args.output_fkdict}")


if __name__ == "__main__":
    main()
