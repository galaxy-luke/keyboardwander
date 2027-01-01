#!/usr/bin/env python3
"""
Zero-dependency i18n extractor and strict verification gate for Android App UI packs.

Usage:
  python scripts/verify_app_i18n.py --extract-ref <path-to-zh-tw-ref.json>
  python scripts/verify_app_i18n.py
  python scripts/verify_app_i18n.py --langs zh-cn,en,ja,ko
"""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ANDROID_DIR = ROOT / "android-app"
PACK_DIR = ANDROID_DIR / "app" / "src" / "main" / "assets" / "i18n"

BUNDLED_LANGS = [
    "zh-cn", "en",
    "ja", "ko", "vi", "th", "id", "ms", "fil", "my", "km", "lo",
    "es", "fr", "de", "pt", "it", "ru",
]

PLACEHOLDER_RE = re.compile(r"\{([a-zA-Z0-9_]+)\}")
CJK_RE = re.compile(r"[\u4E00-\u9FFF]")
FORBIDDEN_LEAK_RE = re.compile(
    r"7533967|像素白板|點陣彩蛋|手感測驗室|pixel_board|dev_touch_lab|pixel\s+board|touch\s+lab",
    re.IGNORECASE,
)

# Matches AppI18n.t("key", "zhTwFallback") or AppI18n.tf("key", "zhTwFallback", ...)
T_CALL_RE = re.compile(
    r'AppI18n\.t(?:f)?\(\s*"([^"]+)"\s*,\s*"((?:\\.|[^"\\])*)"'
)

SCRIPT_CHECKS: dict[str, tuple[str, re.Pattern[str]]] = {
    "zh-cn": ("Simplified Chinese", re.compile(r"[简隐私离线语言键盘设置国切换选择]")),
    "ja": ("Japanese Kana", re.compile(r"[\u3040-\u30FF]")),
    "ko": ("Korean Hangul", re.compile(r"[\uAC00-\uD7AF]")),
    "th": ("Thai", re.compile(r"[\u0E00-\u0E7F]")),
    "my": ("Myanmar", re.compile(r"[\u1000-\u109F]")),
    "km": ("Khmer", re.compile(r"[\u1780-\u17FF]")),
    "lo": ("Lao", re.compile(r"[\u0E80-\u0EFF]")),
    "ru": ("Cyrillic", re.compile(r"[\u0400-\u04FF]")),
    "vi": ("Vietnamese diacritics", re.compile(r"[ăâđêôơưĂÂĐÊÔƠƯàáạảãèéẹẻẽìíịỉĩòóọỏõùúụủũỳýỵỷỹ]")),
}

# Keys where literal Chinese demo chars (e.g. ㄋㄕㄅㄕ, 繁中, 簡中, 繁/En) are intentional in non-CJK locales.
ALLOWED_NON_CJK_DEMO_KEYS = {
    "basic.c1.short_sub",
    "ext.tip",
    "ext.cap.zh_tw",
    "ext.cap.zh_cn",
    "tx.name.zh",
    "tx.name.ja",
    "tx.short.zh",
    "app.wordmark",
    "official.desc",
    "gest.opencc.sub",
    "guide.c4.desc",
    "ergo.repair.desc_bal",
    "modecard.py_full.desc",
}


def unescape_kt(raw: str) -> str:
    return re.sub(
        r'\\([nt"\\])',
        lambda m: {"n": "\n", "t": "\t", '"': '"', "\\": "\\"}[m.group(1)],
        raw,
    )


def extract_all_keys() -> tuple[dict[str, str], list[str]]:
    keys: dict[str, str] = {}
    conflicts: list[str] = []

    def record(k: str, v: str, source: str) -> None:
        if k in keys and keys[k] != v:
            conflicts.append(f"conflict for '{k}' in {source}: {keys[k]!r} vs {v!r}")
        else:
            keys[k] = v

    # 1. Static AppI18n.t / AppI18n.tf calls in src/main
    allowed_dynamic_prefixes = (
        "theme.name.", "theme.cat.", "ext.name.", "ext.desc.", "ext.cap.",
        "tx.name.", "tx.short.", "flick.", "basic.tier.", "voice.cap.",
        "voice.punct.", "voice.pack.",
    )
    for kt in sorted(ANDROID_DIR.rglob("*.kt")):
        parts = kt.parts
        if "build" in parts or "test" in parts or "androidTest" in parts:
            continue
        if "src" not in parts or "main" not in parts:
            continue
        text = kt.read_text(encoding="utf-8")
        for m in T_CALL_RE.finditer(text):
            k = m.group(1)
            if "$" in k:
                if not any(k.startswith(p) for p in allowed_dynamic_prefixes):
                    conflicts.append(f"untracked dynamic i18n key template '{k}' in {kt.name}")
                continue
            record(k, unescape_kt(m.group(2)), kt.name)

    # 2. ThemeCatalog dynamic keys
    theme_kt = ANDROID_DIR / "ipc-contract" / "src" / "main" / "java" / "com" / "keyboardwander" / "ipc" / "ThemeCatalog.kt"
    theme_text = theme_kt.read_text(encoding="utf-8")
    for m in re.finditer(r'ImeThemePalette\(\s*id\s*=\s*"([^"]+)",\s*displayName\s*=\s*"([^"]+)"', theme_text):
        record(f"theme.name.{m.group(1)}", unescape_kt(m.group(2)), "ThemeCatalog.kt")

    palette_kt = ANDROID_DIR / "ipc-contract" / "src" / "main" / "java" / "com" / "keyboardwander" / "ipc" / "ImeThemePalette.kt"
    if palette_kt.is_file():
        pal_text = palette_kt.read_text(encoding="utf-8")
        cat_block = re.search(r"enum class ThemeCategory[^{]*\{(.*?)\}", pal_text, re.DOTALL)
        if cat_block:
            for m in re.finditer(r'([A-Z_]+)\s*\(\s*"[^"]+"\s*,\s*"([^"]+)"\s*\)', cat_block.group(1)):
                record(f"theme.cat.{m.group(1).lower()}", unescape_kt(m.group(2)), "ImeThemePalette.kt")

    # 3. ExtLanguageCatalog dynamic keys
    ext_kt = ANDROID_DIR / "ipc-contract" / "src" / "main" / "java" / "com" / "keyboardwander" / "ipc" / "ExtLanguageCatalog.kt"
    ext_text = ext_kt.read_text(encoding="utf-8")
    for m in re.finditer(
        r'LangEntry\(\s*id\s*=\s*"([^"]+)",\s*displayName\s*=\s*"([^"]+)",\s*shortLabel\s*=\s*"[^"]+",\s*keyBadge\s*=\s*"[^"]+",\s*scriptSummary\s*=\s*"([^"]+)"',
        ext_text,
    ):
        lid, dname, summary = m.groups()
        record(f"ext.name.{lid}", unescape_kt(dname), "ExtLanguageCatalog.kt")
        record(f"ext.desc.{lid}", unescape_kt(summary), "ExtLanguageCatalog.kt")
    record("ext.cap.zh_tw", "繁中", "ExtLanguageCatalog.kt")
    record("ext.cap.zh_cn", "簡中", "ExtLanguageCatalog.kt")
    record("ext.cap.en", "En", "ExtLanguageCatalog.kt")
    cap_block = re.search(r"fun quickCapsuleLabelOf\([^)]*\)[^{]*when[^{]*\{(.*?)\n\s*\}", ext_text, re.DOTALL)
    if cap_block:
        for m in re.finditer(r'"([a-z0-9_]+)"\s*->\s*"([^"]+)"', cap_block.group(1)):
            record(f"ext.cap.{m.group(1)}", unescape_kt(m.group(2)), "ExtLanguageCatalog.kt")

    # 4. TranslateLanguageCatalog dynamic keys
    tx_kt = ANDROID_DIR / "ipc-contract" / "src" / "main" / "java" / "com" / "keyboardwander" / "ipc" / "TranslateLanguageCatalog.kt"
    tx_text = tx_kt.read_text(encoding="utf-8")
    for m in re.finditer(r'LangInfo\(\s*"([^"]+)"\s*,\s*"([^"]+)"\s*,\s*"([^"]+)"', tx_text):
        code, dname, sname = m.groups()
        record(f"tx.name.{code}", unescape_kt(dname), "TranslateLanguageCatalog.kt")
        record(f"tx.short.{code}", unescape_kt(sname), "TranslateLanguageCatalog.kt")

    # 5. QuickFlickCatalog dynamic keys
    qf_kt = ANDROID_DIR / "ipc-contract" / "src" / "main" / "java" / "com" / "keyboardwander" / "ipc" / "QuickFlickCatalog.kt"
    qf_text = qf_kt.read_text(encoding="utf-8")
    for m in re.finditer(r'QuickFlickOption\(\s*([A-Z0-9_]+)\s*,\s*"([^"]+)"\s*,\s*"([^"]+)"\s*,\s*"([^"]+)"\s*\)', qf_text):
        const_name, title, short, desc = m.groups()
        val_m = re.search(rf'const val {const_name}\s*=\s*"([^"]+)"', qf_text)
        if val_m:
            oid = val_m.group(1)
            record(f"flick.title.{oid}", unescape_kt(title), "QuickFlickCatalog.kt")
            record(f"flick.short.{oid}", unescape_kt(short), "QuickFlickCatalog.kt")
            record(f"flick.desc.{oid}", unescape_kt(desc), "QuickFlickCatalog.kt")

    # 6. BasicSettingsProjection tiers
    bp_kt = ANDROID_DIR / "app-settings" / "src" / "main" / "java" / "com" / "keyboardwander" / "settings" / "BasicSettingsProjection.kt"
    bp_text = bp_kt.read_text(encoding="utf-8")
    for enum_name, prefix, pat in [
        ("HeightTier", "basic.tier.height", r'([A-Z]+)\(\s*\d+\s*,\s*"([^"]+)"'),
        ("FontTier", "basic.tier.font", r'([A-Z_]+)\(\s*\d+\s*,\s*\d+\s*,\s*"([^"]+)"'),
        ("HapticTier", "basic.tier.haptic", r'([A-Z]+)\(\s*"([^"]+)"'),
        ("SoundTier", "basic.tier.sound", r'([A-Z]+)\(\s*"([^"]+)"'),
    ]:
        blk = re.search(rf"enum class {enum_name}[^{{]*\{{(.*?);", bp_text, re.DOTALL)
        if blk:
            for m in re.finditer(pat, blk.group(1)):
                record(f"{prefix}.{m.group(1).lower()}", unescape_kt(m.group(2)), "BasicSettingsProjection.kt")

    # 7. KeyboardWanderPrefs voice capsule color names (voice.cap.1..10)
    prefs_kt = ANDROID_DIR / "ipc-contract" / "src" / "main" / "java" / "com" / "keyboardwander" / "ipc" / "KeyboardWanderPrefs.kt"
    prefs_text = prefs_kt.read_text(encoding="utf-8")
    cap_names_blk = re.search(r"val VOICE_CAPSULE_COLOR_NAMES\s*:\s*List<String>\s*=\s*listOf\((.*?)\)", prefs_text, re.DOTALL)
    if cap_names_blk:
        names = re.findall(r'"((?:\\.|[^"\\])*)"', cap_names_blk.group(1))
        for idx, nm in enumerate(names, start=1):
            record(f"voice.cap.{idx}", unescape_kt(nm), "KeyboardWanderPrefs.kt")
    else:
        conflicts.append("failed to parse VOICE_CAPSULE_COLOR_NAMES in KeyboardWanderPrefs.kt")

    # 8. VoiceSpokenPunctuationEngine.BUILTIN_SPECS (voice.punct.<bit>)
    punct_consts: dict[str, int] = {}
    for m in re.finditer(r"const val (VOICE_PUNCT_[A-Z_]+)\s*=\s*1\s+shl\s+(\d+)", prefs_text):
        punct_consts[m.group(1)] = 1 << int(m.group(2))
    vp_kt = ANDROID_DIR / "ipc-contract" / "src" / "main" / "java" / "com" / "keyboardwander" / "ipc" / "VoiceSpokenPunctuationEngine.kt"
    vp_text = vp_kt.read_text(encoding="utf-8")
    vp_blk = re.search(r"val BUILTIN_SPECS\s*:\s*List<BuiltinSpec>\s*=\s*listOf\((.*?)\n\s*\)", vp_text, re.DOTALL)
    if vp_blk:
        for m in re.finditer(
            r'BuiltinSpec\(\s*bit\s*=\s*KeyboardWanderPrefs\.(VOICE_PUNCT_[A-Z_]+)\s*,\s*label\s*=\s*"((?:\\.|[^"\\])*)"',
            vp_blk.group(1),
        ):
            cname, lbl = m.group(1), unescape_kt(m.group(2))
            if cname in punct_consts:
                record(f"voice.punct.{punct_consts[cname]}", lbl, "VoiceSpokenPunctuationEngine.kt")
            else:
                conflicts.append(f"unknown VOICE_PUNCT constant '{cname}' in VoiceSpokenPunctuationEngine.kt")
    else:
        conflicts.append("failed to parse BUILTIN_SPECS in VoiceSpokenPunctuationEngine.kt")

    # 9. VoiceModelDownloader.Pack (voice.pack.<id>.{name,tier,license,adv})
    vmd_kt = ANDROID_DIR / "app-settings" / "src" / "main" / "java" / "com" / "keyboardwander" / "settings" / "VoiceModelDownloader.kt"
    vmd_text = vmd_kt.read_text(encoding="utf-8")
    vmd_blk = re.search(r"enum class Pack\([^)]*\)\s*\{(.*?)\n\s*;", vmd_text, re.DOTALL)
    if vmd_blk:
        pack_re = re.compile(
            r'id\s*=\s*"([^"]+)".*?'
            r'displayName\s*=\s*"((?:\\.|[^"\\])*)".*?'
            r'tierLabel\s*=\s*"((?:\\.|[^"\\])*)".*?'
            r'licenseLabel\s*=\s*"((?:\\.|[^"\\])*)".*?'
            r'advantageText\s*=\s*"((?:\\.|[^"\\])*)"',
            re.DOTALL,
        )
        pack_count = 0
        for m in pack_re.finditer(vmd_blk.group(1)):
            pid, dname, tlabel, llabel, adv = m.groups()
            record(f"voice.pack.{pid}.name", unescape_kt(dname), "VoiceModelDownloader.kt")
            record(f"voice.pack.{pid}.tier", unescape_kt(tlabel), "VoiceModelDownloader.kt")
            record(f"voice.pack.{pid}.license", unescape_kt(llabel), "VoiceModelDownloader.kt")
            record(f"voice.pack.{pid}.adv", unescape_kt(adv), "VoiceModelDownloader.kt")
            pack_count += 1
        if pack_count == 0:
            conflicts.append("parsed 0 Pack entries in VoiceModelDownloader.kt")
    else:
        conflicts.append("failed to parse enum class Pack in VoiceModelDownloader.kt")

    return dict(sorted(keys.items())), conflicts


DYNAMIC_KEY_FILES = {"QuickFlickCatalog.kt"}
DYNAMIC_FALLBACK_FILES = {
    "ExtLanguageCatalog.kt",
    "KeyboardWanderPrefs.kt",
    "QuickFlickCatalog.kt",
    "ThemeCatalog.kt",
    "TranslateLanguageCatalog.kt",
    "VoiceSpokenPunctuationEngine.kt",
    "VoiceModelDownloader.kt",
    "BasicSettingsProjection.kt",
}

CATALOG_PROPERTY_ALLOW_FILES = {
    "VoiceModelDownloader.kt",
    "ThemeCatalog.kt",
    "ImeThemePalette.kt",
    "ExtLanguageCatalog.kt",
    "TranslateLanguageCatalog.kt",
}

HARDCODED_CJK_ALLOW_FILES = {
    # Dev-only hidden modules
    "DevTouchLabContract.kt",
    "DevTouchLabEngine.kt",
    "DevTouchLabAnalyzer.kt",
    "DevTouchLabActivity.kt",
    "DevTouchLabOverlay.kt",
    "PixelBoardManager.kt",
    "PixelBoardOverlay.kt",
    "PixelBoardView.kt",
    "PixelPackParser.kt",
    "PixelKeycapRenderer.kt",
    # Non-UI linguistic data tables & layout keycaps
    "AppLocaleResolver.kt",
    "VoiceTranscriptGuard.kt",
    "OfflinePunctuationSuggester.kt",
    "AutoDictLearner.kt",
    "BopomofoRubyLayout.kt",
    "StrokeInputEngine.kt",
    "KeySpec.kt",
    "ZhuyinKeyMap.kt",
    "ZhuyinSyllable.kt",
    "PinyinTable.kt",
    "VoiceSpokenPunctuationEngine.kt",
    "ExtLanguageCatalog.kt",
    "TranslateLanguageCatalog.kt",
    "ThemeCatalog.kt",
    "ImeThemePalette.kt",
    "QuickFlickCatalog.kt",
    "VoiceModelDownloader.kt",
    "KeyboardWanderPrefs.kt",
    "InputModeCarouselHelper.kt",
    "EmojiKaomojiPanelView.kt",
    "ExternalDictImporter.kt",
    "SettingsSearchCatalog.kt",
}


def strip_kt_comments_keep_lines(text: str) -> list[str]:
    """Removes // and /* */ comments outside string literals while preserving line count."""
    out: list[str] = []
    i = 0
    n = len(text)
    in_str = False
    in_block = False
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if in_block:
            if ch == "*" and nxt == "/":
                in_block = False
                i += 2
            elif ch == "\n":
                out.append("\n")
                i += 1
            else:
                i += 1
        elif in_str:
            out.append(ch)
            if ch == "\\" and i + 1 < n:
                out.append(text[i + 1])
                i += 2
            elif ch == '"':
                in_str = False
                i += 1
            else:
                i += 1
        else:
            if ch == "/" and nxt == "/":
                while i < n and text[i] != "\n":
                    i += 1
            elif ch == "/" and nxt == "*":
                in_block = True
                i += 2
            elif ch == '"':
                in_str = True
                out.append(ch)
                i += 1
            else:
                out.append(ch)
                i += 1
    return "".join(out).splitlines()


def run_strict_source_audits() -> list[str]:
    issues: list[str] = []
    call_start_re = re.compile(r"AppI18n\.t(?:f)?\s*\(")
    str_lit_re = re.compile(r'"((?:\\.|[^"\\])*)"')

    # A. Non-literal / concatenation guard on all AppI18n.t / tf calls
    for kt in sorted(ANDROID_DIR.rglob("*.kt")):
        parts = kt.parts
        if "build" in parts or "test" in parts or "androidTest" in parts:
            continue
        if "src" not in parts or "main" not in parts:
            continue
        text = kt.read_text(encoding="utf-8")
        for m in call_start_re.finditer(text):
            pos = m.end()
            while pos < len(text) and text[pos].isspace():
                pos += 1
            km = str_lit_re.match(text, pos)
            if not km:
                if kt.name not in DYNAMIC_KEY_FILES:
                    ln = text.count("\n", 0, m.start()) + 1
                    issues.append(f"[concat-guard] {kt.name}:{ln}: non-literal i18n key")
                continue
            key = km.group(1)
            pos = km.end()
            while pos < len(text) and text[pos].isspace():
                pos += 1
            if pos >= len(text) or text[pos] != ",":
                continue
            pos += 1
            while pos < len(text) and text[pos].isspace():
                pos += 1
            vm = str_lit_re.match(text, pos)
            if not vm:
                if kt.name not in DYNAMIC_FALLBACK_FILES:
                    ln = text.count("\n", 0, m.start()) + 1
                    issues.append(f"[concat-guard] {kt.name}:{ln}: non-literal fallback for '{key}'")
                continue
            pos2 = vm.end()
            while pos2 < len(text) and text[pos2].isspace():
                pos2 += 1
            if pos2 < len(text) and text[pos2] == "+":
                ln = text.count("\n", 0, m.start()) + 1
                issues.append(f"[concat-guard] {kt.name}:{ln}: '+' concat on fallback for '{key}'")

    # B. SettingsSearchCatalog.matchText anchor integrity
    cat_kt = ANDROID_DIR / "app-settings" / "src" / "main" / "java" / "com" / "keyboardwander" / "settings" / "SettingsSearchCatalog.kt"
    cat_txt = cat_kt.read_text(encoding="utf-8")
    tag_re = re.compile(r'(?:anchorTag|tag)\s*=\s*"([^"]+)"')
    found_tags: set[str] = set()
    for p in (ANDROID_DIR / "app-settings" / "src" / "main").rglob("*.kt"):
        if p.name == "SettingsSearchCatalog.kt":
            continue
        for m in tag_re.finditer(p.read_text(encoding="utf-8")):
            found_tags.add(m.group(1))
    anchor_count = 0
    for m in re.finditer(r'matchText\s*=\s*"([^"]+)"([^\)]*)', cat_txt):
        if "devOnly = true" in m.group(2):
            continue
        anchor_count += 1
        a = m.group(1)
        if a not in found_tags:
            issues.append(f"[anchor] SettingsSearchCatalog matchText '{a}' missing explicit tag/anchorTag in :app-settings")
    if anchor_count == 0:
        issues.append("[anchor] parsed 0 non-devOnly matchText anchors in SettingsSearchCatalog.kt")

    # C. Raw catalog property leak check (.displayName / .tierLabel / .advantageText / quickCapsuleLabelOf)
    raw_prop_re = re.compile(r"\.(?:displayName|tierLabel|advantageText)\b|\bquickCapsuleLabelOf\s*\(")
    for mod in ("app-settings", "ime"):
        for p in sorted((ANDROID_DIR / mod / "src" / "main").rglob("*.kt")):
            if p.name in CATALOG_PROPERTY_ALLOW_FILES:
                continue
            for ln, line in enumerate(strip_kt_comments_keep_lines(p.read_text(encoding="utf-8")), start=1):
                if raw_prop_re.search(line):
                    issues.append(f"[raw-catalog] {p.name}:{ln}: {line.strip()[:120]}")

    # D. Hardcoded CJK audit across public modules (:ipc-contract, :app-settings, :ime, :offline_ai)
    # Tight allowlist for canonical internal identifiers, dev-only blocks, keycaps, and field heuristics.
    allow_line_re = re.compile(
        r"AppI18n\.t(?:f)?\(|"
        r'\b(?:anchorTag|tag)\s*=\s*"|'
        r'CalStep\(|'
        r'GROUP_(?:ALL|EN|ZH_TW|ZH_CN)\s*(?:=|to\s)|'
        r'when\s*\((?:raw|groupKey|tag)\)|'
        r'^\s*"(?:金融銀行|行動支付|加密錢包|密碼管家|安全驗證|金融安全)"\s*->|'
        r'^\s*"(?:載入中|聆聽中|轉寫中|已暫停|待機)"\s*->|'
        r'^\s*VoiceContract\.STATE_[A-Z_]+\s*->\s*"(?:載入中|聆聽中|轉寫中|已暫停)"|'
        r'voiceStateTag\s*[=]|'
        r'setVoiceStateTag\(|'
        r'meta\.contains\(|'
        r'convertText\(modeId,\s*"好"\)|'
        r'pixel(?:Duration|State)Label|formatPixel|PIXEL_BOARD_DURATION_PERSISTENT|'
        r'^\s*(?:ms|durationMs)\s*<=\s*0\s*->\s*"(?:播完停 1 秒|停1s關)"|'
        r'^\s*ms\s*%\s*1000\s*==\s*0\s*->\s*"\$\{ms / 1000\} 秒"|'
        r'^\s*else\s*->\s*String\.format\(Locale\.US,\s*"%\.1f 秒"|'
        r'^\s*"(?:persistent|playing)"\s*->|^\s*else\s*->\s*"待機"|'
        r'^\s*(?:val customTag|sb\.append\("(?:圖包：|繪製效能：))|'
        r'^\s*return ":px |'
        r'^\s*(?:LOW|STANDARD|HIGH|LARGE|EXTRA_LARGE|OFF|LIGHT|CRISP|FIRM|TACTILE|MUTE|SYSTEM|SOFT|RED|BROWN|BLUE)\(|'
        r'^\s*KIND_JA_KANJI\s*->\s*"日文漢字詞庫|'
        r'^\s*KeyboardWanderPrefs\.DOUBLE_PINYIN_|'
        r'^\s*TipTier\(|'
        r'^\s*private var (?:colLabels|leftSideLabel|rightSideLabel)\s*=|'
        r'KeyCell\("(?:En/中|中/En)"|'
        r'canvas\.drawText\("(?:中/En|簡)"|"中/En"|'
        r'makeTextPill\("繁"\)|tradSimpBtn\.text\s*=|langPill\.text\s*=|^\s*text\s*=\s*"ZH 繁"|'
        r'PrefixRule\(|^\s*return\s+"金融安全"|^\s*"(?:com|io|org|tw|app|keepass2android)\.[^"]+"\s+to\s+"|'
        r'Casio LCD|點陣|盲打|本機測驗暫存 Log|進階 / 開發者診斷|實體 0 網路庫|adb 推入指令|已複製：\$cmd|'
        r'像素白板|手感測驗室|開發者模式|'
        r'^\s*"(?:繁中|簡中)"\s*$'
    )
    for mod in ("ipc-contract", "app-settings", "ime", "offline_ai"):
        for p in sorted((ANDROID_DIR / mod / "src" / "main").rglob("*.kt")):
            if p.name in HARDCODED_CJK_ALLOW_FILES:
                continue
            if p.name.startswith(("DevTouchLab", "PixelBoard")):
                continue
            lines = strip_kt_comments_keep_lines(p.read_text(encoding="utf-8"))
            joined_window_allow = False
            for ln, line in enumerate(lines, start=1):
                stripped = line.strip()
                if stripped.startswith("AppI18n.t(") or stripped.startswith("AppI18n.tf("):
                    joined_window_allow = True
                if '"' not in line or not CJK_RE.search(line):
                    if stripped.endswith(")") or not stripped:
                        joined_window_allow = False
                    continue
                if joined_window_allow or allow_line_re.search(line):
                    if stripped.endswith(")"):
                        joined_window_allow = False
                    continue
                # Skip multiline AppI18n.t/tf 2nd arg (line immediately after AppI18n.t/tf()
                prev = lines[ln - 2].strip() if ln >= 2 else ""
                prev2 = lines[ln - 3].strip() if ln >= 3 else ""
                if (
                    "AppI18n.t(" in prev or "AppI18n.tf(" in prev
                    or ("AppI18n.t(" in prev2 or "AppI18n.tf(" in prev2)
                ):
                    continue
                # Skip LayoutSpec Bopomofo/stroke keycap tables & punctuation sets
                if p.name == "LayoutSpec.kt" and not re.search(r'label\s*=\s*"[^"]*(?:空白|清除|分段|裝甲|符號|返回|更多|表情|注音|雙拼|全拼|許氏|倚天)', line):
                    continue
                if p.name in ("CompactVoiceStripView.kt", "HandwritingPadView.kt") and re.search(r'^\s*(?:listOf|addRightBtn|makeBtn|makeTile|onQuickPunctuation|onQuickLiteralClick)\(', stripped) and len(CJK_RE.findall(line)) <= 1:
                    continue
                issues.append(f"[hardcoded-cjk] {mod}/{p.name}:{ln}: {stripped[:130]}")

    return issues


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--extract-ref", default="", help="Write canonical zh-tw reference JSON to this path")
    ap.add_argument("--langs", default="", help="Comma-separated subset of bundled locale slugs")
    args = ap.parse_args()

    extracted, conflicts = extract_all_keys()
    errors: list[str] = list(conflicts)
    errors.extend(run_strict_source_audits())

    # Ensure zero dev leaks or stale 4-model voice copy in extracted public zh-tw source keys
    stale_zh_re = re.compile(r"串流 / 極速|請切極速|请切极速|4\s*色膠囊|4\s*色胶囊")
    for k, v in extracted.items():
        if FORBIDDEN_LEAK_RE.search(k) or FORBIDDEN_LEAK_RE.search(v):
            errors.append(f"[zh-tw] [dev-leak] key={k!r} val={v[:40]!r}")
        if stale_zh_re.search(v):
            errors.append(f"[zh-tw] [stale-copy] key={k!r} val={v[:40]!r}")
        if "\\\n" in v:
            errors.append(f"[zh-tw] [escape-guard] double-escaped backslash+newline in '{k}'")

    if args.extract_ref:
        out_path = pathlib.Path(args.extract_ref)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(extracted, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"EXTRACTED {len(extracted)} keys -> {out_path}")
        if errors:
            for e in errors:
                print(f"  - {e}")
            return 1
        return 0

    expected_keys = set(extracted.keys())
    target_langs = [s.strip() for s in args.langs.split(",") if s.strip()] if args.langs else BUNDLED_LANGS

    for slug in target_langs:
        lp = PACK_DIR / f"app_{slug}.json"
        if not lp.is_file():
            errors.append(f"[{slug}] missing {lp.relative_to(ROOT)}")
            continue
        raw = lp.read_text(encoding="utf-8")
        for m in FORBIDDEN_LEAK_RE.finditer(raw):
            errors.append(f"[{slug}] [dev-leak] matched {m.group(0)!r}")
        if slug == "zh-cn" and "零隐私" in raw:
            errors.append("[zh-cn] [semantic-guard] contains inverted term '零隐私' (use '零个人数据'/'零个人信息')")
        try:
            data = json.loads(raw)
        except Exception as exc:
            errors.append(f"[{slug}] invalid JSON: {exc}")
            continue
        if not isinstance(data, dict):
            errors.append(f"[{slug}] root JSON must be an object")
            continue

        keys = set(data.keys())
        for k in sorted(expected_keys - keys):
            errors.append(f"[{slug}] missing key '{k}'")
        for k in sorted(keys - expected_keys):
            errors.append(f"[{slug}] extra key '{k}'")

        for k in sorted(expected_keys & keys):
            val = data[k]
            if not isinstance(val, str) or not val.strip():
                errors.append(f"[{slug}] empty or non-string value for '{k}'")
                continue
            if "\\\n" in val:
                errors.append(f"[{slug}] [escape-guard] double-escaped backslash+newline in '{k}'")
            zh_ph = sorted(PLACEHOLDER_RE.findall(extracted[k]))
            val_ph = sorted(PLACEHOLDER_RE.findall(val))
            if zh_ph != val_ph:
                errors.append(f"[{slug}] placeholder mismatch in '{k}': expected {zh_ph}, got {val_ph}")

        if slug in SCRIPT_CHECKS:
            label, pat = SCRIPT_CHECKS[slug]
            combined = " ".join(str(v) for v in data.values())
            matches = len(pat.findall(combined))
            if matches < 100:
                errors.append(f"[{slug}] too few {label} characters ({matches} < 100)")

        if slug not in {"zh-cn", "ja"}:
            cjk_leak = []
            for k, v in data.items():
                if k in ALLOWED_NON_CJK_DEMO_KEYS or not isinstance(v, str):
                    continue
                if len(CJK_RE.findall(v)) >= 2:
                    cjk_leak.append(k)
            if cjk_leak:
                errors.append(f"[{slug}] untranslated CJK text in {len(cjk_leak)} key(s): {cjk_leak[:10]}")

    if errors:
        print(f"FAIL: verify_app_i18n found {len(errors)} issue(s):")
        for e in errors[:80]:
            print(f"  - {e}")
        if len(errors) > 80:
            print(f"  ... and {len(errors) - 80} more")
        return 1

    print(
        f"PASS: app i18n verified ({len(target_langs)} pack(s), {len(expected_keys)} keys, "
        f"0 placeholder mismatches, 0 untranslated CJK, 0 dev leaks)."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
