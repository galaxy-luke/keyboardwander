#!/usr/bin/env python3
"""
Keyboard-Wander Offline Lexicon Pipeline (MIT / Apache-2.0 clean data only)
Compiles:
  1. fk_shorthand.fkdict  - Read-only mmap 6-bit packed Bopomofo initial-code Top-16 phrase index
                            (derived strictly from MIT McBopomofo cooked data.txt).
  2. fk_symspell_en.fkdict - Read-only mmap flat SymSpell (maxEditDistance=1) English index
                             (derived from MIT wolfgarbe/SymSpell frequency_dictionary_en_82_765.txt).

Binary header (64 bytes, little-endian, 64-byte aligned sections):
  magic[8]             = b"FKDICT01"
  format_version (u32) = 1
  min_abi_version(u32) = 1
  kind           (u32) = 1 (SHORTHAND) | 2 (SYMSPELL_EN)
  flags          (u32) = 0
  table0_offset  (u32)
  table0_count   (u32)
  table1_offset  (u32)
  table1_count   (u32)
  table2_offset  (u32)
  table2_count   (u32)
  strpool_offset (u32)
  strpool_size   (u32)
  payload_sha256[8]    = first 8 bytes of SHA-256 over payload [64..]
"""

import argparse
import hashlib
import math
import os
import pathlib
import struct
import sys
from collections import defaultdict

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from fkdict_kinds import FKDICT_KIND_SHORTHAND, FKDICT_KIND_SYMSPELL_EN

# All 37 Bopomofo symbols -> IDs 1..37 (fits in 6 bits, max 10 syllables in uint64_t)
BPMF_SYMBOLS = (
    "ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙ"
    "ㄧㄨㄩ"
    "ㄚㄛㄜㄝㄞㄟㄠㄡㄢㄣㄤㄥㄦ"
)
BPMF_TO_ID = {ch: idx + 1 for idx, ch in enumerate(BPMF_SYMBOLS)}
TONE_CHARS = set("ˊˇˋ˙")
MAX_SHORTHAND_SYLLABLES = 8
MAX_SHORTHAND_POSTINGS = 16
MAX_SYMSPELL_POSTINGS = 8

HEADER_FMT = "<8s12I8s"
assert struct.calcsize(HEADER_FMT) == 64


def align64(n: int) -> int:
    return (n + 63) & ~63


def fnv1a_64(data: bytes) -> int:
    h = 0xCBF29CE484222325
    for b in data:
        h ^= b
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def pack_bpmf_initials(syllable_keys: list[str]) -> int:
    """Pack 1..8 Bopomofo initial IDs (6 bits each) + length in top 4 bits."""
    n = len(syllable_keys)
    if n < 1 or n > MAX_SHORTHAND_SYLLABLES:
        return 0
    packed = n << 60
    for i, syl in enumerate(syllable_keys):
        if not syl:
            return 0
        # First non-tone Bopomofo symbol of the syllable (includes zero-initial medials/vowels)
        ch = syl[0]
        sym_id = BPMF_TO_ID.get(ch, 0)
        if sym_id == 0:
            return 0
        packed |= sym_id << (i * 6)
    return packed


# Gentle prior (+0.6 log-prob) for ultra-common Taiwan daily mobile chat words that are
# underrepresented in formal book/news corpora (McBopomofo phrase.occ).
TW_CHAT_SHORTHAND_PRIOR = {
    "我要", "謝謝", "手機", "電腦", "軟體", "開會", "下班", "回家", "吃飯",
    "今天", "明天", "大家", "問題", "台灣", "台北", "捷運", "高鐵", "沒問題",
    "不好意思", "對不起", "等一下", "是不是", "為什麼", "怎麼辦", "不知道", "我知道",
}


def compile_shorthand(data_txt_path: str, out_path: str) -> dict:
    groups: dict[int, dict[str, float]] = defaultdict(dict)
    total_phrases = 0

    with open(data_txt_path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split(" ")
            if len(parts) < 3:
                continue
            reading, phrase, score_s = parts[0], parts[1], parts[2]
            if reading.startswith("_"):
                continue
            # Skip raw Bopomofo glyph entries (U+3105..U+312F)
            if len(phrase) == 1 and "\u3105" <= phrase <= "\u312f":
                continue
            syllables = reading.split("-")
            if len(syllables) < 1 or len(syllables) > MAX_SHORTHAND_SYLLABLES:
                continue
            key = pack_bpmf_initials(syllables)
            if key == 0:
                continue
            try:
                score = float(score_s)
            except ValueError:
                continue
            total_phrases += 1
            if phrase in TW_CHAT_SHORTHAND_PRIOR:
                score += 0.65
            prev = groups[key].get(phrase)
            if prev is None or score > prev:
                groups[key][phrase] = score

    # Build deduplicated string pool & sorted index table
    str_to_loc: dict[str, tuple[int, int]] = {}
    str_pool = bytearray()

    def intern_str(s: str) -> tuple[int, int]:
        loc = str_to_loc.get(s)
        if loc is not None:
            return loc
        b = s.encode("utf-8")
        off = len(str_pool)
        str_pool.extend(b)
        loc = (off, len(b))
        str_to_loc[s] = loc
        return loc

    sorted_keys = sorted(groups.keys())
    index_buf = bytearray()
    postings_buf = bytearray()
    posting_cursor = 0

    for key in sorted_keys:
        # Sort descending by score, then lexicographically for determinism
        ranked = sorted(groups[key].items(), key=lambda kv: (-kv[1], kv[0]))[:MAX_SHORTHAND_POSTINGS]
        count = len(ranked)
        index_buf.extend(struct.pack("<QIH H", key, posting_cursor, count, 0))
        for phrase, score in ranked:
            off, slen = intern_str(phrase)
            score_q = max(-32768, min(32767, int(round(score * 100.0))))
            postings_buf.extend(struct.pack("<IHh", off, slen, score_q))
        posting_cursor += count

    # Layout: Header(64) | IndexTable | PostingsTable | StringPool
    t0_off = 64
    t1_off = align64(t0_off + len(index_buf))
    t2_off = t1_off  # unused for shorthand
    sp_off = align64(t1_off + len(postings_buf))

    payload = bytearray()
    payload.extend(index_buf)
    payload.extend(b"\x00" * (t1_off - (t0_off + len(index_buf))))
    payload.extend(postings_buf)
    payload.extend(b"\x00" * (sp_off - (t1_off + len(postings_buf))))
    payload.extend(str_pool)

    digest8 = hashlib.sha256(payload).digest()[:8]
    header = struct.pack(
        HEADER_FMT,
        b"FKDICT01",
        1,  # format_version
        1,  # min_abi_version
        FKDICT_KIND_SHORTHAND,  # kind = SHORTHAND
        0,  # flags
        t0_off, len(sorted_keys),
        t1_off, posting_cursor,
        t2_off, 0,
        sp_off, len(str_pool),
        digest8,
    )

    with open(out_path, "wb") as out:
        out.write(header)
        out.write(payload)

    return {
        "out_path": out_path,
        "bytes": 64 + len(payload),
        "input_phrases": total_phrases,
        "unique_keys": len(sorted_keys),
        "total_postings": posting_cursor,
        "unique_strings": len(str_to_loc),
    }


# Minimal MIT-authored modern abbreviations / tech terms missing from 2012 Ngram corpus
MODERN_EN_SUPPLEMENT = [
    ("ok", 50000000), ("app", 30000000), ("wifi", 25000000), ("github", 15000000),
    ("api", 20000000), ("ios", 20000000), ("android", 20000000), ("iphone", 25000000),
    ("docker", 10000000), ("sdk", 10000000), ("ndk", 5000000), ("apk", 8000000),
    ("gpu", 10000000), ("cpu", 15000000), ("ram", 15000000), ("ssd", 10000000),
    ("url", 20000000), ("pdf", 20000000), ("usb", 15000000), ("bug", 15000000),
    ("asap", 12000000), ("fyi", 10000000), ("btw", 10000000), ("thx", 8000000),
    ("pls", 8000000), ("lol", 15000000), ("omg", 10000000), ("pm", 20000000),
    ("line", 40000000),
]


def compile_symspell_en(freq_path: str, out_path: str, max_words: int = 85000) -> dict:
    words: list[tuple[str, int]] = []
    seen: set[str] = set()
    for w, freq in MODERN_EN_SUPPLEMENT:
        seen.add(w)
        words.append((w, freq))
    with open(freq_path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            parts = line.split()
            if len(parts) < 2:
                continue
            w = parts[0].lower()
            if len(w) < 2 or len(w) > 24 or not w.isascii() or not w.isalpha():
                continue
            if w in seen:
                continue
            try:
                freq = int(parts[1])
            except ValueError:
                continue
            seen.add(w)
            words.append((w, freq))

    # Sort ALL entries by descending frequency BEFORE truncating so high-freq words near EOF (e.g. "hi") are kept!
    words.sort(key=lambda wf: (-wf[1], wf[0]))
    words = words[:max_words]

    # Table 0: WordsTable ({u32 str_off, u16 str_len, u16 log_freq_x100})
    words_buf = bytearray()
    str_pool = bytearray()
    delete_map: dict[int, list[int]] = defaultdict(list)

    # Pass 1: Insert ALL exact word hashes first so 1-char deletes NEVER evict real exact words (e.g. "hi", "ear", "ate")!
    encoded_words: list[bytes] = []
    for wid, (w, freq) in enumerate(words):
        wb = w.encode("ascii")
        encoded_words.append(wb)
        off = len(str_pool)
        str_pool.extend(wb)
        lf = int(round(math.log10(max(1, freq)) * 100.0))
        lf = max(0, min(65535, lf))
        words_buf.extend(struct.pack("<IHH", off, len(wb), lf))

        h0 = fnv1a_64(wb)
        lst0 = delete_map[h0]
        if len(lst0) < MAX_SYMSPELL_POSTINGS and wid not in lst0:
            lst0.append(wid)

    # Pass 2: Populate 1-char delete hashes (maxEditDistance = 1) into remaining bucket slots
    for wid, wb in enumerate(encoded_words):
        if len(wb) >= 3:
            seen_del: set[int] = set()
            for i in range(len(wb)):
                d = wb[:i] + wb[i + 1:]
                hd = fnv1a_64(d)
                if hd in seen_del:
                    continue
                seen_del.add(hd)
                lst = delete_map[hd]
                if len(lst) < MAX_SYMSPELL_POSTINGS and wid not in lst:
                    lst.append(wid)

    # Table 1: DeleteIndexTable (sorted by u64 hash: {u64 hash, u32 posting_start, u16 count, u16 rsv})
    # Table 2: PostingsTable (u32 word_id)
    sorted_hashes = sorted(delete_map.keys())
    index_buf = bytearray()
    postings_buf = bytearray()
    posting_cursor = 0

    for h in sorted_hashes:
        wids = delete_map[h]
        index_buf.extend(struct.pack("<QIHH", h, posting_cursor, len(wids), 0))
        for wid in wids:
            postings_buf.extend(struct.pack("<I", wid))
        posting_cursor += len(wids)

    t0_off = 64
    t1_off = align64(t0_off + len(words_buf))
    t2_off = align64(t1_off + len(index_buf))
    sp_off = align64(t2_off + len(postings_buf))

    payload = bytearray()
    payload.extend(words_buf)
    payload.extend(b"\x00" * (t1_off - (t0_off + len(words_buf))))
    payload.extend(index_buf)
    payload.extend(b"\x00" * (t2_off - (t1_off + len(index_buf))))
    payload.extend(postings_buf)
    payload.extend(b"\x00" * (sp_off - (t2_off + len(postings_buf))))
    payload.extend(str_pool)

    digest8 = hashlib.sha256(payload).digest()[:8]
    header = struct.pack(
        HEADER_FMT,
        b"FKDICT01",
        1,  # format_version
        1,  # min_abi_version
        FKDICT_KIND_SYMSPELL_EN,  # kind = SYMSPELL_EN
        0,  # flags
        t0_off, len(words),
        t1_off, len(sorted_hashes),
        t2_off, posting_cursor,
        sp_off, len(str_pool),
        digest8,
    )

    with open(out_path, "wb") as out:
        out.write(header)
        out.write(payload)

    return {
        "out_path": out_path,
        "bytes": 64 + len(payload),
        "words": len(words),
        "unique_delete_hashes": len(sorted_hashes),
        "total_postings": posting_cursor,
    }


def main():
    parser = argparse.ArgumentParser(description="Compile Keyboard-Wander .fkdict mmap binaries")
    parser.add_argument("--mcb-data", required=True, help="Path to cooked McBopomofo data.txt")
    parser.add_argument("--en-freq", required=True, help="Path to SymSpell frequency_dictionary_en_82_765.txt")
    parser.add_argument("--out-dir", required=True, help="Output directory")
    parser.add_argument("--max-en-words", type=int, default=40000)
    args = parser.parse_args()

    os.makedirs(args.out_dir, exist_ok=True)
    sh_stats = compile_shorthand(args.mcb_data, os.path.join(args.out_dir, "fk_shorthand.fkdict"))
    en_stats = compile_symspell_en(args.en_freq, os.path.join(args.out_dir, "fk_symspell_en.fkdict"), args.max_en_words)

    print(f"[shorthand]   {sh_stats['bytes']/1024/1024:.2f} MB | phrases={sh_stats['input_phrases']} keys={sh_stats['unique_keys']} postings={sh_stats['total_postings']}")
    print(f"[symspell_en] {en_stats['bytes']/1024/1024:.2f} MB | words={en_stats['words']} hashes={en_stats['unique_delete_hashes']} postings={en_stats['total_postings']}")


if __name__ == "__main__":
    main()
