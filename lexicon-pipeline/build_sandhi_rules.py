#!/usr/bin/env python3
"""
Derives systematic Taiwan Mandarin tone-sandhi variants ('一' and '不') strictly from MIT
McBopomofo data.txt (zero CC BY-ND / CC BY-SA dictionary sources).

Outputs a declarative TopicPack JSON consumed by build_overlay_fkdict.py.
"""

from __future__ import annotations

import argparse
import json
import pathlib


def is_fourth_tone(syllable: str) -> bool:
    return syllable.endswith("ˋ")


def derive_sandhi_entries(data_txt: pathlib.Path, max_entries: int = 2000) -> list[dict]:
    existing_keys: set[tuple[str, str]] = set()
    rows: list[tuple[str, str, float]] = []

    for raw in data_txt.read_text(encoding="utf-8").splitlines():
        if not raw or raw.startswith("#") or "_punctuation" in raw:
            continue
        parts = raw.split()
        if len(parts) != 3:
            continue
        reading, phrase, score_s = parts
        try:
            score = float(score_s)
        except ValueError:
            continue
        existing_keys.add((reading, phrase))
        if score < -6.2 or "-" not in reading:
            continue
        if phrase.startswith(("一", "不")) or "一" in phrase or "不" in phrase:
            rows.append((reading, phrase, score))

    rows.sort(key=lambda r: r[2], reverse=True)
    entries: list[dict] = []
    seen_out: set[tuple[str, str]] = set()

    for reading, phrase, score in rows:
        if len(entries) >= max_entries:
            break
        syls = reading.split("-")
        if len(syls) != len(phrase) or len(syls) < 2:
            continue
        # Only derive sandhi on high-value colloquial/common '一' / '不' positions.
        for i in range(len(syls) - 1):
            ch = phrase[i]
            nxt = syls[i + 1]
            cur = syls[i]
            alt_cur: str | None = None
            if ch == "一" and cur == "ㄧ":
                alt_cur = "ㄧˊ" if is_fourth_tone(nxt) else "ㄧˋ"
            elif ch == "一" and cur in ("ㄧˊ", "ㄧˋ"):
                alt_cur = "ㄧ"
            elif ch == "不" and cur == "ㄅㄨˋ" and is_fourth_tone(nxt):
                alt_cur = "ㄅㄨˊ"
            elif ch == "不" and cur == "ㄅㄨˊ" and is_fourth_tone(nxt):
                alt_cur = "ㄅㄨˋ"
            if alt_cur is None:
                continue
            alt_syls = list(syls)
            alt_syls[i] = alt_cur
            alt_reading = "-".join(alt_syls)
            key = (alt_reading, phrase)
            if key in existing_keys or key in seen_out:
                continue
            seen_out.add(key)
            entries.append({
                "reading": alt_reading,
                "text": phrase,
                "action": "boost",
                "score_delta": 0.4,
                "style": "all",
            })
            break

    return entries


def main() -> None:
    parser = argparse.ArgumentParser(description="Derive MIT tone-sandhi TopicPack JSON")
    parser.add_argument("data_txt", type=pathlib.Path)
    parser.add_argument("output_json", type=pathlib.Path)
    parser.add_argument("--max-entries", type=int, default=2000)
    args = parser.parse_args()

    entries = derive_sandhi_entries(args.data_txt, max_entries=args.max_entries)
    spec = {
        "kind": "topic_pack",
        "source_license": "MIT (derived from openvanilla/McBopomofo data.txt)",
        "entries": entries,
    }
    args.output_json.parent.mkdir(parents=True, exist_ok=True)
    args.output_json.write_text(json.dumps(spec, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Derived {len(entries)} sandhi entries -> {args.output_json}")


if __name__ == "__main__":
    main()
