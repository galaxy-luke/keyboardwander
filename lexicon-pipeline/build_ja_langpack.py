#!/usr/bin/env python3
"""
Keyboard-Wander Offline Japanese Kanji Langpack Compiler (BSD-3-Clause Google Mozc OSS dictionary only).

Compiles `data/dictionary_oss/dictionary00.txt` .. `dictionary09.txt` into a zero-copy
FKDICT01 binary (`kind = 7`, `JA_KANJI`) for read-only mmap lookup in `:multilingual`.
Filters out `スペル訂正` spell-correction comments (and excludes `name_entries` /
`dictionary_imported_*`), deduplicates `(reading, surface)` by lowest Mozc cost, and keeps
the top `max_entries` (default 100,000) ranked by ascending cost without external `id.def`
POS filtering (retaining high-frequency forms for single-lookup prefix completion).

Binary contract (64-byte header, little-endian, 64-byte aligned sections):
  Header  (<8s12I8s, 64B): magic="FKDICT01", format_version=1, min_abi_version=7, kind=7,
                           flags=0, table0_offset=64, table0_count, table1_offset, table1_count,
                           table2_offset=0, table2_count=0, strpool_offset, strpool_size, payload_sha256[8]
  Table 0 (<IIHH, 12B)   : reading_off(u32), entry_start(u32), reading_len(u16), entry_count(u16)
                           Strictly ascending unsigned UTF-8 byte order on reading.
  Table 1 (<IHH, 8B)     : surface_off(u32), surface_len(u16), cost_u16(u16)
                           Sorted ascending by cost_u16 within each reading slice (lower = more frequent).
  StrPool                : Deduplicated UTF-8 byte pool.
"""

from __future__ import annotations

import argparse
import hashlib
import os
import pathlib
import re
import struct
import sys
import tempfile
from collections import defaultdict

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from fkdict_kinds import FKDICT_KIND_JA_KANJI

HEADER_FMT = "<8s12I8s"
TABLE0_FMT = "<IIHH"
TABLE1_FMT = "<IHH"
assert struct.calcsize(HEADER_FMT) == 64
assert struct.calcsize(TABLE0_FMT) == 12
assert struct.calcsize(TABLE1_FMT) == 8

MOZC_OSS_DICT_RE = re.compile(r"^dictionary0[0-9]\.txt$")
FORBIDDEN_LICENSE_RE = re.compile(
    r"\b(?:AGPL|LGPL|GPL-?[23]|GPLv[23]|CC[\s\-]BY[\s\-]ND|CC[\s\-]BY[\s\-]SA|CC[\s\-]BY[\s\-]NC)\b",
    re.IGNORECASE,
)


def align64(n: int) -> int:
    return (n + 63) & ~63


def is_valid_hiragana_reading(reading: str) -> bool:
    if not reading or len(reading) > 64:
        return False
    for ch in reading:
        cp = ord(ch)
        if not ((0x3041 <= cp <= 0x3096) or cp == 0x30FC):
            return False
    return True


def verify_bsd_license(license_path: pathlib.Path) -> None:
    if not license_path.is_file():
        raise ValueError(f"Missing Mozc LICENSE file: {license_path}")
    text = license_path.read_text(encoding="utf-8", errors="replace")
    if "Redistribution and use in source and binary forms" not in text:
        raise ValueError(f"License file is not BSD-3-Clause: {license_path}")
    m = FORBIDDEN_LICENSE_RE.search(text)
    if m:
        raise ValueError(f"Forbidden license token '{m.group(0)}' found in {license_path}")


def parse_mozc_dir(mozc_dir: pathlib.Path, max_entries: int = 100_000) -> list[tuple[str, str, int]]:
    if not mozc_dir.is_dir():
        raise ValueError(f"Mozc dictionary directory not found: {mozc_dir}")
    # STRICT provenance filter: ONLY dictionary00.txt .. dictionary09.txt
    dict_files = sorted(
        p for p in mozc_dir.iterdir() if p.is_file() and MOZC_OSS_DICT_RE.match(p.name)
    )
    if not dict_files:
        raise ValueError(f"No dictionary00..09.txt files found in {mozc_dir}")

    dedup: dict[tuple[str, str], int] = {}
    for df in dict_files:
        with df.open("r", encoding="utf-8") as f:
            for raw in f:
                line = raw.rstrip("\r\n")
                if not line or line.startswith("#"):
                    continue
                parts = line.split("\t")
                if len(parts) < 5:
                    continue
                reading, _lid, _rid, cost_str, surface = parts[0], parts[1], parts[2], parts[3], parts[4]
                comment = parts[5] if len(parts) >= 6 else ""
                if "スペル訂正" in comment:
                    continue
                if not is_valid_hiragana_reading(reading):
                    continue
                surface = surface.strip()
                if not surface:
                    continue
                if len(reading.encode("utf-8")) > 65535 or len(surface.encode("utf-8")) > 65535:
                    continue
                try:
                    cost = max(0, min(65535, int(cost_str)))
                except ValueError:
                    continue
                key = (reading, surface)
                prev = dedup.get(key)
                if prev is None or cost < prev:
                    dedup[key] = cost

    ranked = sorted(
        ((r, s, c) for (r, s), c in dedup.items()),
        key=lambda item: (item[2], item[0].encode("utf-8"), item[1].encode("utf-8")),
    )
    return ranked[:max_entries]


def build_ja_fkdict_bytes(entries: list[tuple[str, str, int]], min_abi_version: int = 7) -> bytes:
    if not entries:
        raise ValueError("Cannot build empty ja_kanji FKDICT")

    grouped: dict[str, list[tuple[str, int]]] = defaultdict(list)
    for reading, surface, cost in entries:
        grouped[reading].append((surface, max(0, min(65535, cost))))

    sorted_readings = sorted(grouped.keys(), key=lambda r: r.encode("utf-8"))

    strpool = bytearray()
    str_cache: dict[bytes, tuple[int, int]] = {}

    def intern(text: str) -> tuple[int, int]:
        b = text.encode("utf-8")
        hit = str_cache.get(b)
        if hit is not None:
            return hit
        off = len(strpool)
        strpool.extend(b)
        loc = (off, len(b))
        str_cache[b] = loc
        return loc

    table0_buf = bytearray()
    table1_buf = bytearray()
    entry_cursor = 0

    for reading in sorted_readings:
        r_off, r_len = intern(reading)
        surfaces = sorted(grouped[reading], key=lambda sc: (sc[1], sc[0].encode("utf-8")))
        if len(surfaces) > 65535:
            surfaces = surfaces[:65535]
        table0_buf.extend(struct.pack(TABLE0_FMT, r_off, entry_cursor, r_len, len(surfaces)))
        for surface, cost in surfaces:
            s_off, s_len = intern(surface)
            table1_buf.extend(struct.pack(TABLE1_FMT, s_off, s_len, cost))
        entry_cursor += len(surfaces)

    t0_off = 64
    t1_off = align64(t0_off + len(table0_buf))
    sp_off = align64(t1_off + len(table1_buf))

    payload = bytearray()
    payload.extend(table0_buf)
    payload.extend(b"\x00" * (t1_off - (t0_off + len(table0_buf))))
    payload.extend(table1_buf)
    payload.extend(b"\x00" * (sp_off - (t1_off + len(table1_buf))))
    payload.extend(strpool)

    if len(sorted_readings) > 2_000_000:
        raise ValueError(f"Reading count exceeds 2,000,000 limit: {len(sorted_readings)}")
    if entry_cursor > 2_000_000:
        raise ValueError(f"Surface entry count exceeds 2,000,000 limit: {entry_cursor}")
    total_bytes = 64 + len(payload)
    if total_bytes > 32 * 1024 * 1024:
        raise ValueError(f"Compiled ja_kanji FKDICT exceeds 32 MiB limit: {total_bytes} bytes")

    digest8 = hashlib.sha256(payload).digest()[:8]
    header = struct.pack(
        HEADER_FMT,
        b"FKDICT01",
        1,                      # format_version
        min_abi_version,        # min_abi_version
        FKDICT_KIND_JA_KANJI,   # kind = 7
        0,                      # flags
        t0_off, len(sorted_readings),
        t1_off, entry_cursor,
        0, 0,                   # table2 unused
        sp_off, len(strpool),
        digest8,
    )
    return header + bytes(payload)


def _lookup_in_blob(blob: bytes, target: str) -> list[str]:
    magic, fmt_ver, _min_abi, kind, _flags, t0_off, t0_cnt, t1_off, t1_cnt, t2_off, t2_cnt, sp_off, sp_sz, sha8 = (
        struct.unpack_from(HEADER_FMT, blob, 0)
    )
    assert magic == b"FKDICT01"
    assert fmt_ver == 1
    assert kind == FKDICT_KIND_JA_KANJI == 7
    assert t2_off == 0 and t2_cnt == 0
    assert hashlib.sha256(blob[64:]).digest()[:8] == sha8

    target_b = target.encode("utf-8")
    lo, hi = 0, t0_cnt - 1
    prev_b = b""
    for i in range(t0_cnt):
        ro, es, rl, ec = struct.unpack_from(TABLE0_FMT, blob, t0_off + i * 12)
        rb = blob[sp_off + ro : sp_off + ro + rl]
        assert i == 0 or rb > prev_b, "Readings not strictly sorted by UTF-8 bytes"
        assert es + ec <= t1_cnt
        prev_b = rb

    while lo <= hi:
        mid = (lo + hi) // 2
        ro, es, rl, ec = struct.unpack_from(TABLE0_FMT, blob, t0_off + mid * 12)
        rb = blob[sp_off + ro : sp_off + ro + rl]
        if rb == target_b:
            out: list[str] = []
            for j in range(es, es + ec):
                so, sl, _cost = struct.unpack_from(TABLE1_FMT, blob, t1_off + j * 8)
                assert so + sl <= sp_sz
                out.append(blob[sp_off + so : sp_off + so + sl].decode("utf-8"))
            return out
        if rb < target_b:
            lo = mid + 1
        else:
            hi = mid - 1
    return []


def run_self_test() -> None:
    with tempfile.TemporaryDirectory() as tmp:
        td = pathlib.Path(tmp)
        bad_lic = td / "BAD_LICENSE"
        bad_lic.write_text("GNU General Public License v3", encoding="utf-8")
        try:
            verify_bsd_license(bad_lic)
            raise AssertionError("Expected ValueError on non-BSD license")
        except ValueError:
            pass

        good_lic = td / "LICENSE"
        good_lic.write_text(
            "Copyright 2010-2026 Google LLC.\n"
            "Redistribution and use in source and binary forms, with or without modification, are permitted.\n",
            encoding="utf-8",
        )
        verify_bsd_license(good_lic)

        mozc_dir = td / "dictionary_oss"
        mozc_dir.mkdir()
        (mozc_dir / "dictionary00.txt").write_text(
            "にほんご\t1\t1\t3200\t日本語\n"
            "にほんご\t1\t1\t4100\tニホンゴ\n"
            "にほんご\t1\t1\t2900\t日本語\n"
            "ありがとう\t1\t1\t2500\tありがとう\n"
            "ありがとう\t1\t1\t3800\t有難う\n"
            "ありかと\t1\t1\t1000\tありがとう\tスペル訂正\n"
            "らーめん\t1\t1\t2800\tラーメン\n"
            "ABC\t1\t1\t1000\tAlpha\n",
            encoding="utf-8",
        )
        # Forbidden side file must be ignored completely
        (mozc_dir / "name_entries.txt").write_text("たろう\t1\t1\t100\t太郎\n", encoding="utf-8")

        entries = parse_mozc_dir(mozc_dir, max_entries=100)
        blob = build_ja_fkdict_bytes(entries)
        assert _lookup_in_blob(blob, "にほんご") == ["日本語", "ニホンゴ"]
        assert _lookup_in_blob(blob, "ありがとう") == ["ありがとう", "有難う"]
        assert _lookup_in_blob(blob, "らーめん") == ["ラーメン"]
        assert _lookup_in_blob(blob, "ありかと") == [], "Spell-correction entry must be filtered"
        assert _lookup_in_blob(blob, "たろう") == [], "name_entries.txt must be ignored"
        print(f"JA_LANGPACK_SELF_TEST_OK entries={len(entries)} bytes={len(blob)} kind={FKDICT_KIND_JA_KANJI}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Compile BSD-3-Clause Google Mozc OSS dict to FKDICT01 kind=7")
    parser.add_argument("--mozc-dir", type=pathlib.Path, help="Path to Mozc data/dictionary_oss directory")
    parser.add_argument("--license", type=pathlib.Path, help="Path to Mozc BSD-3-Clause LICENSE file")
    parser.add_argument("--out", type=pathlib.Path, help="Output .fkdict path (e.g. lang_ja_kanji.fkdict)")
    parser.add_argument("--max-entries", type=int, default=100_000)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    if args.self_test:
        run_self_test()
        return

    if not args.mozc_dir or not args.license or not args.out:
        parser.error("--mozc-dir, --license, and --out are required unless --self-test is given")

    verify_bsd_license(args.license)
    entries = parse_mozc_dir(args.mozc_dir, max_entries=args.max_entries)
    blob = build_ja_fkdict_bytes(entries)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_bytes(blob)
    sha512 = hashlib.sha512(blob).hexdigest()
    print(f"Wrote {len(blob)} bytes ({len(entries)} entries, kind={FKDICT_KIND_JA_KANJI}) -> {args.out}")
    print(f"SHA-512: {sha512}")


if __name__ == "__main__":
    main()
