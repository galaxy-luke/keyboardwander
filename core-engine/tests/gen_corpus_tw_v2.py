#!/usr/bin/env python3
"""
Generates a frozen, reproducible 340-case stratified Taiwan benchmark (corpus_tw_v2.jsonl):
  - 140 full-syllable sentences (100 from corpus_tw_200 + 40 new chat/formal; 70 dev / 70 holdout)
  -  40 hard homophone phrases/sentences (20 dev / 20 holdout)
  -  30 Track R out-of-order transposition single-syllable/short cases (15 dev / 15 holdout)
  -  30 context-aware numeric + classifier cases with explicit preceding context (15 dev / 15 holdout)
  -  50 Bopomofo initial-code shorthand cases (from corpus_tw_200; 25 dev / 25 holdout)
  -  50 mixed CN/EN + 1-edit English typo + collision cases (from corpus_tw_200; 25 dev / 25 holdout)

Keeps corpus_tw_200.jsonl completely untouched for historical apples-to-apples comparisons.
"""

import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gen_corpus_tw_200 as v1  # noqa: E402

INITIALS = set("ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙ")
MEDIALS = set("ㄧㄨㄩ")
FINALS = set("ㄚㄛㄜㄝㄞㄟㄠㄡㄢㄣㄤㄥㄦ")
TONES = set("ˊˇˋ˙")


def validate_bpmf_syllable_slots(syl: str) -> None:
    """Ensures a transposition test swaps distinct Bopomofo slots (initial/medial/final)."""
    ini = med = fin = 0
    for ch in syl:
        if ch in INITIALS:
            ini += 1
        elif ch in MEDIALS:
            med += 1
        elif ch in FINALS:
            fin += 1
        elif ch in TONES:
            pass
        else:
            raise ValueError(f"Unknown Bopomofo symbol: {ch!r} in {syl!r}")
    if ini > 1 or med > 1 or fin > 1:
        raise ValueError(f"Duplicate slot in transposition syllable {syl!r}: ini={ini}, med={med}, fin={fin}")


def bpmf_to_daqian_raw(bpmf_seq: str) -> str:
    """Converts raw hyphen-separated Bopomofo (including intentional out-of-order syllables) to Daqian keys."""
    return v1.bpmf_to_daqian_full(bpmf_seq)


# 40 additional full-syllable Taiwan sentences split between chat (colloquial) and formal (written)
EXTRA_FULL_CHAT_DEV = [
    ("你在幹嘛等下要吃飯嗎", "ㄋㄧˇ-ㄗㄞˋ-ㄍㄢˋ-ㄇㄚˊ-ㄉㄥˇ-ㄒㄧㄚˋ-ㄧㄠˋ-ㄔ-ㄈㄢˋ-ㄇㄚ˙"),
    ("這個超讚我也想買一個", "ㄓㄜˋ-ㄍㄜ˙-ㄔㄠ-ㄗㄢˋ-ㄨㄛˇ-ㄧㄝˇ-ㄒㄧㄤˇ-ㄇㄞˇ-ㄧˊ-ㄍㄜ˙"),
    ("欸你今天怎麼那麼晚回來", "ㄟ-ㄋㄧˇ-ㄐㄧㄣ-ㄊㄧㄢ-ㄗㄣˇ-ㄇㄜ˙-ㄋㄚˋ-ㄇㄜ˙-ㄨㄢˇ-ㄏㄨㄟˊ-ㄌㄞˊ"),
    ("隨便都可以看你決定就好", "ㄙㄨㄟˊ-ㄅㄧㄢˋ-ㄉㄡ-ㄎㄜˇ-ㄧˇ-ㄎㄢˋ-ㄋㄧˇ-ㄐㄩㄝˊ-ㄉㄧㄥˋ-ㄐㄧㄡˋ-ㄏㄠˇ"),
    ("剛不小心睡著了抱歉抱歉", "ㄍㄤ-ㄅㄨˋ-ㄒㄧㄠˇ-ㄒㄧㄣ-ㄕㄨㄟˋ-ㄓㄠˊ-ㄌㄜ˙-ㄅㄠˋ-ㄑㄧㄢˋ-ㄅㄠˋ-ㄑㄧㄢˋ"),
    ("我已經到門口了你下來吧", "ㄨㄛˇ-ㄧˇ-ㄐㄧㄥ-ㄉㄠˋ-ㄇㄣˊ-ㄎㄡˇ-ㄌㄜ˙-ㄋㄧˇ-ㄒㄧㄚˋ-ㄌㄞˊ-ㄅㄚ˙"),
    ("明天不用上班真的太開心", "ㄇㄧㄥˊ-ㄊㄧㄢ-ㄅㄨˊ-ㄩㄥˋ-ㄕㄤˋ-ㄅㄢ-ㄓㄣ-ㄉㄜ˙-ㄊㄞˋ-ㄎㄞ-ㄒㄧㄣ"),
    ("那間店排隊排到爆掉了", "ㄋㄚˋ-ㄐㄧㄢ-ㄉㄧㄢˋ-ㄆㄞˊ-ㄉㄨㄟˋ-ㄆㄞˊ-ㄉㄠˋ-ㄅㄠˋ-ㄉㄧㄠˋ-ㄌㄜ˙"),
    ("幫我留一份晚一點過去拿", "ㄅㄤ-ㄨㄛˇ-ㄌㄧㄡˊ-ㄧˊ-ㄈㄣˋ-ㄨㄢˇ-ㄧˋ-ㄉㄧㄢˇ-ㄍㄨㄛˋ-ㄑㄩˋ-ㄋㄚˊ"),
    ("哈囉剛剛在忙現在才看到", "ㄏㄚ-ㄌㄨㄛ-ㄍㄤ-ㄍㄤ-ㄗㄞˋ-ㄇㄤˊ-ㄒㄧㄢˋ-ㄗㄞˋ-ㄘㄞˊ-ㄎㄢˋ-ㄉㄠˋ"),
]

EXTRA_FULL_FORMAL_DEV = [
    ("本系統採用本機離線加密架構", "ㄅㄣˇ-ㄒㄧˋ-ㄊㄨㄥˇ-ㄘㄞˇ-ㄩㄥˋ-ㄅㄣˇ-ㄐㄧ-ㄌㄧˊ-ㄒㄧㄢˋ-ㄐㄧㄚ-ㄇㄧˋ-ㄐㄧㄚˋ-ㄍㄡˋ"),
    ("雙方預計於下月初簽署合作協議", "ㄕㄨㄤ-ㄈㄤ-ㄩˋ-ㄐㄧˋ-ㄩˊ-ㄒㄧㄚˋ-ㄩㄝˋ-ㄔㄨ-ㄑㄧㄢ-ㄕㄨˇ-ㄏㄜˊ-ㄗㄨㄛˋ-ㄒㄧㄝˊ-ㄧˋ"),
    ("請於截止日期前提交最終審查報告", "ㄑㄧㄥˇ-ㄩˊ-ㄐㄧㄝˊ-ㄓˇ-ㄖˋ-ㄑㄧˊ-ㄑㄧㄢˊ-ㄊㄧˊ-ㄐㄧㄠ-ㄗㄨㄟˋ-ㄓㄨㄥ-ㄕㄣˇ-ㄔㄚˊ-ㄅㄠˋ-ㄍㄠˋ"),
    ("本次更新修復多項已知效能瓶頸", "ㄅㄣˇ-ㄘˋ-ㄍㄥ-ㄒㄧㄣ-ㄒㄧㄡ-ㄈㄨˋ-ㄉㄨㄛ-ㄒㄧㄤˋ-ㄧˇ-ㄓ-ㄒㄧㄠˋ-ㄋㄥˊ-ㄆㄧㄥˊ-ㄐㄧㄥˇ"),
    ("所有個人設定皆儲存於加密資料庫", "ㄙㄨㄛˇ-ㄧㄡˇ-ㄍㄜˋ-ㄖㄣˊ-ㄕㄜˋ-ㄉㄧㄥˋ-ㄐㄧㄝ-ㄔㄨˇ-ㄘㄨㄣˊ-ㄩˊ-ㄐㄧㄚ-ㄇㄧˋ-ㄗ-ㄌㄧㄠˋ-ㄎㄨˋ"),
    ("會議紀錄將於明日上午統一寄發", "ㄏㄨㄟˋ-ㄧˋ-ㄐㄧˋ-ㄌㄨˋ-ㄐㄧㄤ-ㄩˊ-ㄇㄧㄥˊ-ㄖˋ-ㄕㄤˋ-ㄨˇ-ㄊㄨㄥˇ-ㄧ-ㄐㄧˋ-ㄈㄚ"),
    ("依據相關法規辦理資料保護作業", "ㄧ-ㄐㄩˋ-ㄒㄧㄤ-ㄍㄨㄢ-ㄈㄚˇ-ㄍㄨㄟ-ㄅㄢˋ-ㄌㄧˇ-ㄗ-ㄌㄧㄠˋ-ㄅㄠˇ-ㄏㄨˋ-ㄗㄨㄛˋ-ㄧㄝˋ"),
    ("財務報表已完成季度內部稽核程序", "ㄘㄞˊ-ㄨˋ-ㄅㄠˋ-ㄅㄧㄠˇ-ㄧˇ-ㄨㄢˊ-ㄔㄥˊ-ㄐㄧˋ-ㄉㄨˋ-ㄋㄟˋ-ㄅㄨˋ-ㄐㄧ-ㄏㄜˊ-ㄔㄥˊ-ㄒㄩˋ"),
    ("評估顯示整體延遲下降超過三成", "ㄆㄧㄥˊ-ㄍㄨ-ㄒㄧㄢˇ-ㄕˋ-ㄓㄥˇ-ㄊㄧˇ-ㄧㄢˊ-ㄔˊ-ㄒㄧㄚˋ-ㄐㄧㄤˋ-ㄔㄠ-ㄍㄨㄛˋ-ㄙㄢ-ㄔㄥˊ"),
    ("研發團隊正持續優化記憶體使用率", "ㄧㄢˊ-ㄈㄚ-ㄊㄨㄢˊ-ㄉㄨㄟˋ-ㄓㄥˋ-ㄔˊ-ㄒㄩˋ-ㄧㄡ-ㄏㄨㄚˋ-ㄐㄧˋ-ㄧˋ-ㄊㄧˇ-ㄕˇ-ㄩㄥˋ-ㄌㄩˋ"),
]

EXTRA_FULL_CHAT_HOLDOUT = [
    ("這禮拜天要不要一起去吃火鍋", "ㄓㄜˋ-ㄌㄧˇ-ㄅㄞˋ-ㄊㄧㄢ-ㄧㄠˋ-ㄅㄨˊ-ㄧㄠˋ-ㄧˋ-ㄑㄧˇ-ㄑㄩˋ-ㄔ-ㄏㄨㄛˇ-ㄍㄨㄛ"),
    ("你手機是不是又沒電關機了", "ㄋㄧˇ-ㄕㄡˇ-ㄐㄧ-ㄕˋ-ㄅㄨˊ-ㄕˋ-ㄧㄡˋ-ㄇㄟˊ-ㄉㄧㄢˋ-ㄍㄨㄢ-ㄐㄧ-ㄌㄜ˙"),
    ("好啦我知道了不用再唸我了", "ㄏㄠˇ-ㄌㄚ˙-ㄨㄛˇ-ㄓ-ㄉㄠˋ-ㄌㄜ˙-ㄅㄨˊ-ㄩㄥˋ-ㄗㄞˋ-ㄋㄧㄢˋ-ㄨㄛˇ-ㄌㄜ˙"),
    ("今天冷到爆出門記得多穿一件", "ㄐㄧㄣ-ㄊㄧㄢ-ㄌㄥˇ-ㄉㄠˋ-ㄅㄠˋ-ㄔㄨ-ㄇㄣˊ-ㄐㄧˋ-ㄉㄜ˙-ㄉㄨㄛ-ㄔㄨㄢ-ㄧˊ-ㄐㄧㄢˋ"),
    ("剛塞在路上可能要再等我一下", "ㄍㄤ-ㄙㄞ-ㄗㄞˋ-ㄌㄨˋ-ㄕㄤˋ-ㄎㄜˇ-ㄋㄥˊ-ㄧㄠˋ-ㄗㄞˋ-ㄉㄥˇ-ㄨㄛˇ-ㄧˊ-ㄒㄧㄚˋ"),
    ("這個梗圖真的好好笑喔", "ㄓㄜˋ-ㄍㄜ˙-ㄍㄥˇ-ㄊㄨˊ-ㄓㄣ-ㄉㄜ˙-ㄏㄠˇ-ㄏㄠˇ-ㄒㄧㄠˋ-ㄛ˙"),
    ("晚點回家順便買點水果回來", "ㄨㄢˇ-ㄉㄧㄢˇ-ㄏㄨㄟˊ-ㄐㄧㄚ-ㄕㄨㄣˋ-ㄅㄧㄢˋ-ㄇㄞˇ-ㄉㄧㄢˇ-ㄕㄨㄟˇ-ㄍㄨㄛˇ-ㄏㄨㄟˊ-ㄌㄞˊ"),
    ("我剛剛才想到鑰匙放在桌上", "ㄨㄛˇ-ㄍㄤ-ㄍㄤ-ㄘㄞˊ-ㄒㄧㄤˇ-ㄉㄠˋ-ㄧㄠˋ-ㄕ˙-ㄈㄤˋ-ㄗㄞˋ-ㄓㄨㄛ-ㄕㄤˋ"),
    ("太扯了吧這樣居然還可以過", "ㄊㄞˋ-ㄔㄜˇ-ㄌㄜ˙-ㄅㄚ˙-ㄓㄜˋ-ㄧㄤˋ-ㄐㄩ-ㄖㄢˊ-ㄏㄞˊ-ㄎㄜˇ-ㄧˇ-ㄍㄨㄛˋ"),
    ("別忘了等一下還要去接小朋友", "ㄅㄧㄝˊ-ㄨㄤˋ-ㄌㄜ˙-ㄉㄥˇ-ㄧˊ-ㄒㄧㄚˋ-ㄏㄞˊ-ㄧㄠˋ-ㄑㄩˋ-ㄐㄧㄝ-ㄒㄧㄠˇ-ㄆㄥˊ-ㄧㄡˇ"),
]

EXTRA_FULL_FORMAL_HOLDOUT = [
    ("本案涉及跨部門資源協調與時程控管", "ㄅㄣˇ-ㄢˋ-ㄕㄜˋ-ㄐㄧˊ-ㄎㄨㄚˋ-ㄅㄨˋ-ㄇㄣˊ-ㄗ-ㄩㄢˊ-ㄒㄧㄝˊ-ㄊㄧㄠˊ-ㄩˇ-ㄕˊ-ㄔㄥˊ-ㄎㄨㄥˋ-ㄍㄨㄢˇ"),
    ("維護作業預計於凌晨兩點至四點執行", "ㄨㄟˊ-ㄏㄨˋ-ㄗㄨㄛˋ-ㄧㄝˋ-ㄩˋ-ㄐㄧˋ-ㄩˊ-ㄌㄧㄥˊ-ㄔㄣˊ-ㄌㄧㄤˇ-ㄉㄧㄢˇ-ㄓˋ-ㄙˋ-ㄉㄧㄢˇ-ㄓˊ-ㄒㄧㄥˊ"),
    ("若有任何疑問歡迎聯繫技術支援信箱", "ㄖㄨㄛˋ-ㄧㄡˇ-ㄖㄣˋ-ㄏㄜˊ-ㄧˊ-ㄨㄣˋ-ㄏㄨㄢ-ㄧㄥˊ-ㄌㄧㄢˊ-ㄒㄧˋ-ㄐㄧˋ-ㄕㄨˋ-ㄓ-ㄩㄢˊ-ㄒㄧㄣˋ-ㄒㄧㄤ"),
    ("本文件僅供專案內部成員查閱使用", "ㄅㄣˇ-ㄨㄣˊ-ㄐㄧㄢˋ-ㄐㄧㄣˇ-ㄍㄨㄥ-ㄓㄨㄢ-ㄢˋ-ㄋㄟˋ-ㄅㄨˋ-ㄔㄥˊ-ㄩㄢˊ-ㄔㄚˊ-ㄩㄝˋ-ㄕˇ-ㄩㄥˋ"),
    ("請確認所有測試案例皆已通過驗證", "ㄑㄧㄥˇ-ㄑㄩㄝˋ-ㄖㄣˋ-ㄙㄨㄛˇ-ㄧㄡˇ-ㄘㄜˋ-ㄕˋ-ㄢˋ-ㄌㄧˋ-ㄐㄧㄝ-ㄧˇ-ㄊㄨㄥ-ㄍㄨㄛˋ-ㄧㄢˋ-ㄓㄥˋ"),
    ("供應商已承諾於本週五前完成交貨", "ㄍㄨㄥ-ㄧㄥˋ-ㄕㄤ-ㄧˇ-ㄔㄥˊ-ㄋㄨㄛˋ-ㄩˊ-ㄅㄣˇ-ㄓㄡ-ㄨˇ-ㄑㄧㄢˊ-ㄨㄢˊ-ㄔㄥˊ-ㄐㄧㄠ-ㄏㄨㄛˋ"),
    ("為確保帳號安全建議定期更新密碼", "ㄨㄟˋ-ㄑㄩㄝˋ-ㄅㄠˇ-ㄓㄤˋ-ㄏㄠˋ-ㄢ-ㄑㄩㄢˊ-ㄐㄧㄢˋ-ㄧˋ-ㄉㄧㄥˋ-ㄑㄧˊ-ㄍㄥ-ㄒㄧㄣ-ㄇㄧˋ-ㄇㄚˇ"),
    ("新版本大幅改善多工處理與穩定性", "ㄒㄧㄣ-ㄅㄢˇ-ㄅㄣˇ-ㄉㄚˋ-ㄈㄨˊ-ㄍㄞˇ-ㄕㄢˋ-ㄉㄨㄛ-ㄍㄨㄥ-ㄔㄨˇ-ㄌㄧˇ-ㄩˇ-ㄨㄣˇ-ㄉㄧㄥˋ-ㄒㄧㄥˋ"),
    ("統計資料顯示使用者留存率穩定成長", "ㄊㄨㄥˇ-ㄐㄧˋ-ㄗ-ㄌㄧㄠˋ-ㄒㄧㄢˇ-ㄕˋ-ㄕˇ-ㄩㄥˋ-ㄓㄜˇ-ㄌㄧㄡˊ-ㄘㄨㄣˊ-ㄌㄩˋ-ㄨㄣˇ-ㄉㄧㄥˋ-ㄔㄥˊ-ㄓㄤˇ"),
    ("我們將持續傾聽回饋並優先修正問題", "ㄨㄛˇ-ㄇㄣ˙-ㄐㄧㄤ-ㄔˊ-ㄒㄩˋ-ㄑㄧㄥ-ㄊㄧㄥ-ㄏㄨㄟˊ-ㄎㄨㄟˋ-ㄅㄧㄥˋ-ㄧㄡ-ㄒㄧㄢ-ㄒㄧㄡ-ㄓㄥˋ-ㄨㄣˋ-ㄊㄧˊ"),
]

# 40 Hard homophone discrimination cases (20 dev / 20 holdout)
HARD_HOMOPHONE_DEV = [
    ("反映問題", "ㄈㄢˇ-ㄧㄥˋ-ㄨㄣˋ-ㄊㄧˊ"),
    ("化學反應", "ㄏㄨㄚˋ-ㄒㄩㄝˊ-ㄈㄢˇ-ㄧㄥˋ"),
    ("基本權利", "ㄐㄧ-ㄅㄣˇ-ㄑㄩㄢˊ-ㄌㄧˋ"),
    ("濫用權力", "ㄌㄢˋ-ㄩㄥˋ-ㄑㄩㄢˊ-ㄌㄧˋ"),
    ("必須遵守", "ㄅㄧˋ-ㄒㄩ-ㄗㄨㄣ-ㄕㄡˇ"),
    ("生活必需品", "ㄕㄥ-ㄏㄨㄛˊ-ㄅㄧˋ-ㄒㄩ-ㄆㄧㄣˇ"),
    ("繳交帳單", "ㄐㄧㄠˇ-ㄐㄧㄠ-ㄓㄤˋ-ㄉㄢ"),
    ("帳號密碼", "ㄓㄤˋ-ㄏㄠˋ-ㄇㄧˋ-ㄇㄚˇ"),
    ("非常值得", "ㄈㄟ-ㄔㄤˊ-ㄓˊ-ㄉㄜ˙"),
    ("應該可以", "ㄧㄥ-ㄍㄞ-ㄎㄜˇ-ㄧˇ"),
    ("重新啟動", "ㄔㄨㄥˊ-ㄒㄧㄣ-ㄑㄧˇ-ㄉㄨㄥˋ"),
    ("確認內容", "ㄑㄩㄝˋ-ㄖㄣˋ-ㄋㄟˋ-ㄖㄨㄥˊ"),
    ("交代事項", "ㄐㄧㄠ-ㄉㄞˋ-ㄕˋ-ㄒㄧㄤˋ"),
    ("度過難關", "ㄉㄨˋ-ㄍㄨㄛˋ-ㄋㄢˊ-ㄍㄨㄢ"),
    ("已經完成", "ㄧˇ-ㄐㄧㄥ-ㄨㄢˊ-ㄔㄥˊ"),
    ("再見面", "ㄗㄞˋ-ㄐㄧㄢˋ-ㄇㄧㄢˋ"),
    ("在辦公室", "ㄗㄞˋ-ㄅㄢˋ-ㄍㄨㄥ-ㄕˋ"),
    ("跑得很快", "ㄆㄠˇ-ㄉㄜ˙-ㄏㄣˇ-ㄎㄨㄞˋ"),
    ("慢慢地走", "ㄇㄢˋ-ㄇㄢˋ-ㄉㄜ˙-ㄗㄡˇ"),
    ("我的手機", "ㄨㄛˇ-ㄉㄜ˙-ㄕㄡˇ-ㄐㄧ"),
]

HARD_HOMOPHONE_HOLDOUT = [
    ("正式聲明", "ㄓㄥˋ-ㄕˋ-ㄕㄥ-ㄇㄧㄥˊ"),
    ("程式錯誤", "ㄔㄥˊ-ㄕˋ-ㄘㄨㄛˋ-ㄨˋ"),
    ("城市交通", "ㄔㄥˊ-ㄕˋ-ㄐㄧㄠ-ㄊㄨㄥ"),
    ("同時執行", "ㄊㄨㄥˊ-ㄕˊ-ㄓˊ-ㄒㄧㄥˊ"),
    ("公司同事", "ㄍㄨㄥ-ㄙ-ㄊㄨㄥˊ-ㄕˋ"),
    ("需要協助", "ㄒㄩ-ㄧㄠˋ-ㄒㄧㄝˊ-ㄓㄨˋ"),
    ("繼續執行", "ㄐㄧˋ-ㄒㄩˋ-ㄓˊ-ㄒㄧㄥˊ"),
    ("訂單金額", "ㄉㄧㄥˋ-ㄉㄢ-ㄐㄧㄣ-ㄜˊ"),
    ("規定事項", "ㄍㄨㄟ-ㄉㄧㄥˋ-ㄕˋ-ㄒㄧㄤˋ"),
    ("維持秩序", "ㄨㄟˊ-ㄔˊ-ㄓˋ-ㄒㄩˋ"),
    ("安裝軟體", "ㄢ-ㄓㄨㄤ-ㄖㄨㄢˇ-ㄊㄧˇ"),
    ("整理資料", "ㄓㄥˇ-ㄌㄧˇ-ㄗ-ㄌㄧㄠˋ"),
    ("避免誤會", "ㄅㄧˋ-ㄇㄧㄢˇ-ㄨˋ-ㄏㄨㄟˋ"),
    ("保留記錄", "ㄅㄠˇ-ㄌㄧㄡˊ-ㄐㄧˋ-ㄌㄨˋ"),
    ("打破紀錄", "ㄉㄚˇ-ㄆㄛˋ-ㄐㄧˋ-ㄌㄨˋ"),
    ("配合時程", "ㄆㄟˋ-ㄏㄜˊ-ㄕˊ-ㄔㄥˊ"),
    ("截止時間", "ㄐㄧㄝˊ-ㄓˇ-ㄕˊ-ㄐㄧㄢ"),
    ("符合標準", "ㄈㄨˊ-ㄏㄜˊ-ㄅㄧㄠ-ㄓㄨㄣˇ"),
    ("影響範圍", "ㄧㄥˇ-ㄒㄧㄤˇ-ㄈㄢˋ-ㄨㄟˊ"),
    ("評估結果", "ㄆㄧㄥˊ-ㄍㄨ-ㄐㄧㄝˊ-ㄍㄨㄛˇ"),
]

# 30 Track R Daqian out-of-order transposition tests (15 dev / 15 holdout)
TRANSPOSITION_DEV = [
    ("這", "ㄜㄓˋ"),
    ("好", "ㄠㄏˇ"),
    ("光", "ㄤㄍㄨ"),
    ("電", "ㄢㄉㄧˋ"),
    ("天", "ㄢㄊㄧ"),
    ("你", "ㄧㄋˇ"),
    ("我", "ㄛㄨˇ"),
    ("很", "ㄣㄏˇ"),
    ("快", "ㄞㄎㄨˋ"),
    ("對", "ㄟㄉㄨˋ"),
    ("沒", "ㄟㄇˊ"),
    ("在", "ㄞㄗˋ"),
    ("看", "ㄢㄎˋ"),
    ("說", "ㄛㄕㄨ"),
    ("個", "ㄜㄍ˙"),
]

TRANSPOSITION_HOLDOUT = [
    ("想", "ㄤㄒㄧˇ"),
    ("要", "ㄠㄧˋ"),
    ("就", "ㄡㄐㄧˋ"),
    ("多", "ㄛㄉㄨ"),
    ("少", "ㄠㄕˇ"),
    ("回", "ㄟㄏㄨˊ"),
    ("來", "ㄞㄌˊ"),
    ("開", "ㄞㄎ"),
    ("買", "ㄞㄇˇ"),
    ("吃", "ㄔ"),
    ("去", "ㄩㄑˋ"),
    ("做", "ㄛㄗㄨˋ"),
    ("把", "ㄚㄅˇ"),
    ("讓", "ㄤㄖˋ"),
    ("過", "ㄛㄍㄨㄛˋ"),
]

# 30 Context-aware numeric + classifier tests (15 dev / 15 holdout)
NUMERIC_CLASSIFIER_DEV = [
    ("216", "巷", "ㄒㄧㄤˋ"),
    ("共3", "項", "ㄒㄧㄤˋ"),
    ("共5", "筆", "ㄅㄧˇ"),
    ("3", "比", "ㄅㄧˇ"),
    ("第2", "版", "ㄅㄢˇ"),
    ("第3", "次", "ㄘˋ"),
    ("12", "樓", "ㄌㄡˊ"),
    ("50", "號", "ㄏㄠˋ"),
    ("100", "元", "ㄩㄢˊ"),
    ("第1", "章", "ㄓㄤ"),
    ("第4", "節", "ㄐㄧㄝˊ"),
    ("共8", "個", "ㄍㄜ˙"),
    ("3", "年", "ㄋㄧㄢˊ"),
    ("5", "月", "ㄩㄝˋ"),
    ("20", "日", "ㄖˋ"),
]

NUMERIC_CLASSIFIER_HOLDOUT = [
    ("18", "巷", "ㄒㄧㄤˋ"),
    ("有4", "項", "ㄒㄧㄤˋ"),
    ("共12", "筆", "ㄅㄧˇ"),
    ("2", "比", "ㄅㄧˇ"),
    ("第5", "版", "ㄅㄢˇ"),
    ("第1", "次", "ㄘˋ"),
    ("7", "樓", "ㄌㄡˊ"),
    ("102", "號", "ㄏㄠˋ"),
    ("250", "元", "ㄩㄢˊ"),
    ("第2", "章", "ㄓㄤ"),
    ("第3", "節", "ㄐㄧㄝˊ"),
    ("共6", "個", "ㄍㄜ˙"),
    ("2", "段", "ㄉㄨㄢˋ"),
    ("25", "歲", "ㄙㄨㄟˋ"),
    ("10", "件", "ㄐㄧㄢˋ"),
]


def main() -> None:
    out_path = os.path.join(HERE, "corpus_tw_v2.jsonl")
    records = []

    # 1. Reuse all 100 v1 full cases + 40 new chat/formal cases
    for idx, (exp, bpmf) in enumerate(v1.FULL_CASES):
        records.append({
            "id": f"full_{idx+1:03d}",
            "split": "dev" if idx < 50 else "holdout",
            "category": "full",
            "style": "chat",
            "keys": v1.bpmf_to_daqian_full(bpmf),
            "expected": exp,
            "english_mode": False,
        })
    extra_full = (
        [(e, b, "dev", "chat") for e, b in EXTRA_FULL_CHAT_DEV]
        + [(e, b, "dev", "formal") for e, b in EXTRA_FULL_FORMAL_DEV]
        + [(e, b, "holdout", "chat") for e, b in EXTRA_FULL_CHAT_HOLDOUT]
        + [(e, b, "holdout", "formal") for e, b in EXTRA_FULL_FORMAL_HOLDOUT]
    )
    for idx, (exp, bpmf, split, style) in enumerate(extra_full):
        records.append({
            "id": f"full_x_{idx+1:03d}",
            "split": split,
            "category": "full",
            "style": style,
            "keys": v1.bpmf_to_daqian_full(bpmf),
            "expected": exp,
            "english_mode": False,
        })

    # 2. Hard homophones
    for idx, (exp, bpmf) in enumerate(HARD_HOMOPHONE_DEV + HARD_HOMOPHONE_HOLDOUT):
        records.append({
            "id": f"hh_{idx+1:03d}",
            "split": "dev" if idx < 20 else "holdout",
            "category": "hard_homophone",
            "keys": v1.bpmf_to_daqian_full(bpmf),
            "expected": exp,
            "english_mode": False,
        })

    # 3. Track R out-of-order transposition (skip single-symbol 'ㄔ' slot-check trivially passes)
    # Replace single-symbol 'ㄔ' and fix duplicate 'ㄛ' in '過' with valid distinct-slot swaps.
    tr_all = list(TRANSPOSITION_DEV + TRANSPOSITION_HOLDOUT)
    tr_all[24] = ("中", "ㄥㄓㄨ")
    tr_all[29] = ("過", "ㄛㄍㄨˋ")
    for idx, (exp, swapped_bpmf) in enumerate(tr_all):
        validate_bpmf_syllable_slots(swapped_bpmf)
        records.append({
            "id": f"tr_{idx+1:03d}",
            "split": "dev" if idx < 15 else "holdout",
            "category": "transposition",
            "keys": bpmf_to_daqian_raw(swapped_bpmf),
            "expected": exp,
            "english_mode": False,
        })

    # 4. Numeric + classifier with preceding context
    for idx, (preceding, exp, bpmf) in enumerate(NUMERIC_CLASSIFIER_DEV + NUMERIC_CLASSIFIER_HOLDOUT):
        records.append({
            "id": f"num_{idx+1:03d}",
            "split": "dev" if idx < 15 else "holdout",
            "category": "numeric_classifier",
            "preceding": preceding,
            "keys": v1.bpmf_to_daqian_full(bpmf),
            "expected": exp,
            "english_mode": False,
        })

    # 5. Shorthand + mixed EN from v1
    for idx, (exp, init) in enumerate(v1.SHORTHAND_CASES):
        records.append({
            "id": f"sh_{idx+1:03d}",
            "split": "dev" if idx < 25 else "holdout",
            "category": "shorthand",
            "keys": v1.bpmf_to_daqian_shorthand(init),
            "expected": exp,
            "english_mode": False,
        })
    for idx, (exp, raw, en_mode) in enumerate(v1.MIXED_EN_CASES):
        records.append({
            "id": f"en_{idx+1:03d}",
            "split": "dev" if idx < 25 else "holdout",
            "category": "mixed_en",
            "keys": raw,
            "expected": exp,
            "english_mode": en_mode,
        })

    assert len(records) == 340, f"Expected 340 cases, got {len(records)}"
    with open(out_path, "w", encoding="utf-8") as f:
        for r in records:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    print(f"Generated {len(records)} stratified cases -> {out_path}")


if __name__ == "__main__":
    main()
