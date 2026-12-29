#!/usr/bin/env python3
"""
Apply minimal MIT-clean Taiwan Zhuyin overrides onto lexicon-pipeline/out/data.txt
while strictly preserving McBopomofo ParselessLM UTF-8 binary-search sort order
(key bytes ascending, score descending within identical key).

Re-runnable & idempotent after every McBopomofo lexicon rebuild.
"""
from __future__ import annotations

import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
OVERRIDES_PATH = ROOT / "lexicon-pipeline" / "tw_builtin_overrides.json"
DEFAULT_DATA_PATH = ROOT / "lexicon-pipeline" / "out" / "data.txt"


def apply_overrides(data_path: pathlib.Path, overrides_path: pathlib.Path) -> None:
    spec = json.loads(overrides_path.read_text(encoding="utf-8"))
    override_map: dict[tuple[str, str], float] = {}
    for item in spec["entries"]:
        reading = item["reading"].strip()
        phrase = item["phrase"].strip()
        score = float(item["score"])
        override_map[(reading, phrase)] = score

    raw_lines = data_path.read_text(encoding="utf-8").splitlines()
    header_lines: list[str] = []
    # Preserve exact McBopomofo key -> list[(phrase, score_str, score_float)]
    # keeping original non-overridden rows untouched and in exact relative order.
    rows_by_key: dict[str, list[tuple[str, str, float]]] = {}
    key_order: list[str] = []
    seen_pairs: set[tuple[str, str]] = set()
    updated = 0

    for line in raw_lines:
        if not line or line.startswith("#"):
            header_lines.append(line)
            continue
        parts = line.split(" ")
        if len(parts) < 3:
            header_lines.append(line)
            continue
        reading, phrase, score_str = parts[0], parts[1], parts[2]
        if reading not in rows_by_key:
            rows_by_key[reading] = []
            key_order.append(reading)
        pair = (reading, phrase)
        if pair in override_map:
            new_score = override_map[pair]
            rows_by_key[reading].append((phrase, f"{new_score:.8f}", new_score))
            seen_pairs.add(pair)
            updated += 1
        else:
            try:
                sc_val = float(score_str)
            except ValueError:
                sc_val = -99.0
            rows_by_key[reading].append((phrase, score_str, sc_val))

    inserted = 0
    for (reading, phrase), new_score in override_map.items():
        if (reading, phrase) in seen_pairs:
            continue
        if reading not in rows_by_key:
            rows_by_key[reading] = []
            key_order.append(reading)
        rows_by_key[reading].append((phrase, f"{new_score:.8f}", new_score))
        inserted += 1

    # Re-sort keys strictly by UTF-8 bytes ascending (ParselessLM binary-search requirement)
    key_order.sort(key=lambda k: k.encode("utf-8"))

    # Re-sort rows ONLY within keys touched by overrides (score descending)
    touched_keys = {r for r, _ in override_map.keys()}
    out_lines: list[str] = list(header_lines)
    for k in key_order:
        group = rows_by_key[k]
        if k in touched_keys:
            group = sorted(group, key=lambda item: -item[2])
        for phrase, score_str, _ in group:
            out_lines.append(f"{k} {phrase} {score_str}")

    data_path.write_text("\n".join(out_lines) + "\n", encoding="utf-8", newline="\n")
    print(f"Applied overrides to {data_path}: updated={updated} inserted={inserted} keys={len(key_order)}")


if __name__ == "__main__":
    dp = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_DATA_PATH
    apply_overrides(dp, OVERRIDES_PATH)
