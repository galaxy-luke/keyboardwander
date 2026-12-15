#!/usr/bin/env python3
"""
Compile a compact, Taiwan-frequency-ranked 5-stroke lookup dictionary (fk_stroke.txt)
strictly from commercial-permissive sources:
  - Stroke sequences: takushun-wu/han-ideographs-stroke-order (CC0-1.0 Universal Public Domain)
  - Unigram frequency ranking: McBopomofo data.txt (MIT License)

Output format (UTF-8, one entry per line, sorted by frequency descending):
  <char>\t<stroke_digits_1_to_5>
Where 1=一(橫), 2=丨(豎), 3=丿(撇), 4=丶(捺), 5=┐(折).
"""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parent.parent
ORDER_TSV = ROOT / "third_party" / "han-ideographs-stroke-order" / "order.tsv"
MCBOPOMOFO_DATA = ROOT / "lexicon-pipeline" / "out" / "data.txt"
OUT_FILE = ROOT / "lexicon-pipeline" / "out" / "fk_stroke.txt"

VALID_STROKES_RE = re.compile(r"^[1-5]+$")


def load_taiwan_char_scores() -> dict[str, float]:
    """Extract best unigram log-probability per single CJK character from MIT McBopomofo data.txt."""
    scores: dict[str, float] = {}
    if not MCBOPOMOFO_DATA.is_file():
        return scores
    with MCBOPOMOFO_DATA.open("r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split()
            if len(parts) < 3:
                continue
            word, score_str = parts[1], parts[2]
            if len(word) != 1:
                continue
            try:
                sc = float(score_str)
            except ValueError:
                continue
            # Ignore 0.0 sentinel entries in McBopomofo data.txt (real log-probs are negative)
            if sc >= -0.001:
                continue
            prev = scores.get(word)
            if prev is None or sc > prev:
                scores[word] = sc
    return scores


def main() -> int:
    if not ORDER_TSV.is_file():
        print(f"ERROR: Missing {ORDER_TSV}", file=sys.stderr)
        return 1

    tw_scores = load_taiwan_char_scores()
    print(f"Loaded {len(tw_scores)} Taiwan unigram character frequencies from MIT data.txt")

    entries: dict[str, str] = {}
    with ORDER_TSV.open("r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.rstrip("\r\n").split("\t")
            if len(parts) < 5:
                continue
            ch = parts[1].strip()
            strokes = parts[4].strip()
            if len(ch) != 1 or not VALID_STROKES_RE.match(strokes):
                continue
            cp = ord(ch)
            # Keep standard CJK Unified Ideographs (0x4E00..0x9FFF) & Extension A (0x3400..0x4DBF)
            if not ((0x4E00 <= cp <= 0x9FFF) or (0x3400 <= cp <= 0x4DBF)):
                continue
            if ch not in entries:
                entries[ch] = strokes

    # Rank: characters present in Taiwan lexicon first (highest log-prob first),
    # followed by remaining CJK characters ordered by shorter stroke count then codepoint.
    ranked = sorted(
        entries.items(),
        key=lambda kv: (
            0 if kv[0] in tw_scores else 1,
            -tw_scores.get(kv[0], -99.0),
            len(kv[1]),
            ord(kv[0]),
        ),
    )

    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    with OUT_FILE.open("w", encoding="utf-8", newline="\n") as out:
        for ch, st in ranked:
            out.write(f"{ch}\t{st}\n")

    size_kb = OUT_FILE.stat().st_size / 1024.0
    print(f"Wrote {len(ranked)} characters to {OUT_FILE} ({size_kb:.1f} KB)")
    print("Top 15 Taiwan-ranked entries:", [f"{c}:{s}" for c, s in ranked[:15]])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
