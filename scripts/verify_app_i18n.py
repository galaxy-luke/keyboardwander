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
    "tx.short.zh",
    "app.wordmark",
    "official.desc",
}


def unescape_kt(raw: str) -> str:
    return (
        raw.replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace('\\"', '"')
        .replace("\\\\", "\\")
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

    return dict(sorted(keys.items())), conflicts


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--extract-ref", default="", help="Write canonical zh-tw reference JSON to this path")
    ap.add_argument("--langs", default="", help="Comma-separated subset of bundled locale slugs")
    args = ap.parse_args()

    extracted, conflicts = extract_all_keys()
    errors: list[str] = list(conflicts)

    # Ensure zero dev leaks in extracted public zh-tw source keys
    for k, v in extracted.items():
        if FORBIDDEN_LEAK_RE.search(k) or FORBIDDEN_LEAK_RE.search(v):
            errors.append(f"[zh-tw] [dev-leak] key={k!r} val={v[:40]!r}")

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
