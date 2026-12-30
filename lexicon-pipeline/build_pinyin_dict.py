#!/usr/bin/env python3
"""
Keyboard-Wander Offline Pinyin Lexicon Compiler (100% MIT McBopomofo data.txt, ZERO GPL!)
Compiles fk_pinyin.fkdict (FKDICT01 kind=3) for zero-copy mmap Pinyin / Double-Pinyin / Fuzzy Pinyin decoding.

Namespaces in sorted FNV-1a-64 key table:
  - "f:<syl1>-<syl2>-..." : exact toneless Hanyu Pinyin syllable sequence (1..8 syllables; v = u-umlaut after n/l)
  - "s:<i1><i2>..."       : Pinyin initial-letter shorthand (2..8 syllables, e.g. s:nh -> 你好, s:tw -> 台灣)
"""

import argparse
import hashlib
import os
import pathlib
import struct
import sys
from collections import defaultdict

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from fkdict_kinds import FKDICT_KIND_PINYIN

HEADER_FMT = "<8s12I8s"
assert struct.calcsize(HEADER_FMT) == 64

TONE_CHARS = set("ˊˇˋ˙")

CONSONANTS = {
    "ㄅ": "b", "ㄆ": "p", "ㄇ": "m", "ㄈ": "f",
    "ㄉ": "d", "ㄊ": "t", "ㄋ": "n", "ㄌ": "l",
    "ㄍ": "g", "ㄎ": "k", "ㄏ": "h",
    "ㄐ": "j", "ㄑ": "q", "ㄒ": "x",
    "ㄓ": "zh", "ㄔ": "ch", "ㄕ": "sh", "ㄖ": "r",
    "ㄗ": "z", "ㄘ": "c", "ㄙ": "s",
}

ZCSR = {"zh", "ch", "sh", "r", "z", "c", "s"}

BARE_VOWELS = {
    "ㄚ": "a", "ㄛ": "o", "ㄜ": "e", "ㄝ": "e",
    "ㄞ": "ai", "ㄟ": "ei", "ㄠ": "ao", "ㄡ": "ou",
    "ㄢ": "an", "ㄣ": "en", "ㄤ": "ang", "ㄥ": "eng",
    "ㄦ": "er",
}

ZERO_INITIAL_I = {
    "": "yi", "ㄚ": "ya", "ㄛ": "yo", "ㄜ": "ye", "ㄝ": "ye",
    "ㄞ": "yai", "ㄠ": "yao", "ㄡ": "you",
    "ㄢ": "yan", "ㄣ": "yin", "ㄤ": "yang", "ㄥ": "ying",
}

CONS_I = {
    "": "i", "ㄚ": "ia", "ㄛ": "io", "ㄜ": "ie", "ㄝ": "ie",
    "ㄠ": "iao", "ㄡ": "iu",
    "ㄢ": "ian", "ㄣ": "in", "ㄤ": "iang", "ㄥ": "ing",
}

ZERO_INITIAL_U = {
    "": "wu", "ㄚ": "wa", "ㄛ": "wo", "ㄞ": "wai", "ㄟ": "wei",
    "ㄢ": "wan", "ㄣ": "wen", "ㄤ": "wang", "ㄥ": "weng",
}

CONS_U = {
    "": "u", "ㄚ": "ua", "ㄛ": "uo", "ㄞ": "uai", "ㄟ": "ui",
    "ㄢ": "uan", "ㄣ": "un", "ㄤ": "uang", "ㄥ": "ong",
}

ZERO_INITIAL_YU = {
    "": "yu", "ㄝ": "yue", "ㄜ": "yue", "ㄢ": "yuan", "ㄣ": "yun", "ㄥ": "yong",
}

JQX_YU = {
    "": "u", "ㄝ": "ue", "ㄜ": "ue", "ㄢ": "uan", "ㄣ": "un", "ㄥ": "iong",
}

NL_YU = {
    "": "v", "ㄝ": "ve", "ㄜ": "ve",
}

# Common daily chat boost (matching Taiwan + Cross-Strait mobile usage)
CHAT_PRIOR = {
    "你好", "謝謝", "我要", "沒有", "什麼", "怎麼", "為什麼", "不是", "可以", "真的",
    "今天", "明天", "現在", "大家", "問題", "台灣", "台北", "手機", "電腦", "軟體",
    "開會", "下班", "回家", "吃飯", "知道", "不知道", "不好意思", "對不起", "沒問題",
    "是不是", "等一下", "怎麼辦", "加油", "晚安", "早安", "哈哈", "好的", "可以嗎",
}


def align64(n: int) -> int:
    return (n + 63) & ~63


def fnv1a_64(data: bytes) -> int:
    h = 0xCBF29CE484222325
    for b in data:
        h ^= b
        h = (h * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return h


def bpmf_syllable_to_pinyin(syl: str) -> str | None:
    clean = "".join(ch for ch in syl if ch not in TONE_CHARS)
    if not clean:
        return None

    idx = 0
    cons = ""
    if clean[0] in CONSONANTS:
        cons = CONSONANTS[clean[0]]
        idx = 1

    rest = clean[idx:]
    if not rest:
        if cons in ZCSR:
            return cons + "i"
        return None

    med = ""
    if rest[0] in ("ㄧ", "ㄨ", "ㄩ"):
        med = rest[0]
        vow = rest[1:]
    else:
        vow = rest

    if med == "ㄧ":
        if not cons:
            return ZERO_INITIAL_I.get(vow)
        f = CONS_I.get(vow)
        return (cons + f) if f else None
    elif med == "ㄨ":
        if not cons:
            return ZERO_INITIAL_U.get(vow)
        f = CONS_U.get(vow)
        return (cons + f) if f else None
    elif med == "ㄩ":
        if not cons:
            return ZERO_INITIAL_YU.get(vow)
        if cons in ("j", "q", "x"):
            f = JQX_YU.get(vow)
            return (cons + f) if f else None
        if cons in ("n", "l"):
            f = NL_YU.get(vow)
            return (cons + f) if f else None
        return None
    else:
        f = BARE_VOWELS.get(vow)
        if not f:
            return None
        return cons + f


def compile_pinyin(data_txt_path: str, out_path: str) -> dict:
    groups: dict[int, dict[str, float]] = defaultdict(dict)
    key_is_single: dict[int, bool] = {}
    total_phrases = 0
    skipped = 0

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
            if len(phrase) == 1 and "\u3105" <= phrase <= "\u312f":
                continue
            bpmf_syls = reading.split("-")
            if len(bpmf_syls) < 1 or len(bpmf_syls) > 8:
                continue
            py_syls: list[str] = []
            ok = True
            for bs in bpmf_syls:
                py = bpmf_syllable_to_pinyin(bs)
                if not py:
                    ok = False
                    break
                py_syls.append(py)
            if not ok:
                skipped += 1
                continue
            try:
                score = float(score_s)
            except ValueError:
                continue

            total_phrases += 1
            if phrase in CHAT_PRIOR:
                score += 0.65

            # 1. Exact toneless syllable sequence key
            full_key_bytes = ("f:" + "-".join(py_syls)).encode("ascii")
            h_full = fnv1a_64(full_key_bytes)
            if len(py_syls) == 1:
                key_is_single[h_full] = True
            prev = groups[h_full].get(phrase)
            if prev is None or score > prev:
                groups[h_full][phrase] = score

            # 2. Pinyin initial shorthand key (2..8 syllables)
            if 2 <= len(py_syls) <= 8:
                init_key_bytes = ("s:" + "".join(s[0] for s in py_syls)).encode("ascii")
                h_init = fnv1a_64(init_key_bytes)
                prev_s = groups[h_init].get(phrase)
                if prev_s is None or score > prev_s:
                    groups[h_init][phrase] = score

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

    for h in sorted_keys:
        limit = 32 if key_is_single.get(h, False) else 10
        ranked = sorted(groups[h].items(), key=lambda kv: (-kv[1], kv[0]))[:limit]
        count = len(ranked)
        index_buf.extend(struct.pack("<QIHH", h, posting_cursor, count, 0))
        for phrase, score in ranked:
            off, slen = intern_str(phrase)
            score_q = max(-32768, min(32767, int(round(score * 100.0))))
            postings_buf.extend(struct.pack("<IHh", off, slen, score_q))
        posting_cursor += count

    t0_off = 64
    t1_off = align64(t0_off + len(index_buf))
    t2_off = t1_off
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
        FKDICT_KIND_PINYIN,  # kind = PINYIN
        0,  # flags
        t0_off, len(sorted_keys),
        t1_off, posting_cursor,
        t2_off, 0,
        sp_off, len(str_pool),
        digest8,
    )

    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, "wb") as out:
        out.write(header)
        out.write(payload)

    return {
        "out_path": out_path,
        "bytes": 64 + len(payload),
        "input_phrases": total_phrases,
        "skipped": skipped,
        "unique_keys": len(sorted_keys),
        "total_postings": posting_cursor,
        "unique_strings": len(str_to_loc),
    }


def main():
    parser = argparse.ArgumentParser(description="Compile Keyboard-Wander MIT Pinyin mmap dict (fk_pinyin.fkdict)")
    parser.add_argument("--mcb-data", default="lexicon-pipeline/out/data.txt")
    parser.add_argument("--out", default="lexicon-pipeline/out/fk_pinyin.fkdict")
    args = parser.parse_args()
    stats = compile_pinyin(args.mcb_data, args.out)
    print(
        f"[pinyin] {stats['bytes']/1024/1024:.2f} MB | phrases={stats['input_phrases']} "
        f"skipped={stats['skipped']} keys={stats['unique_keys']} postings={stats['total_postings']}"
    )


if __name__ == "__main__":
    main()
