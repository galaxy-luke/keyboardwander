#!/usr/bin/env python3
"""
Zero-dependency i18n extractor and strict verification gate for web-site/.

Usage:
  python scripts/verify_web_i18n.py --extract-zh-tw
  python scripts/verify_web_i18n.py
  python scripts/verify_web_i18n.py --langs zh-tw,zh-cn,en,ja
"""

from __future__ import annotations

import argparse
import html
import json
import pathlib
import re
import sys
from html.parser import HTMLParser

ROOT = pathlib.Path(__file__).resolve().parent.parent
WEB_DIR = ROOT / "web-site"
I18N_DIR = WEB_DIR / "i18n"

HTML_FILES = [
    WEB_DIR / "index.html",
    WEB_DIR / "privacy.html",
    WEB_DIR / "terms.html",
]

ALL_LANGS = [
    "zh-tw", "zh-cn", "en",
    "ja", "ko", "vi", "th", "id", "ms", "fil", "my", "km", "lo",
    "es", "fr", "de", "pt", "it", "ru",
]

ALLOWED_HTML_TAGS = {"strong", "code", "em", "br", "span", "a"}
ALLOWED_HTML_ATTRS = {"href", "target", "rel", "referrerpolicy", "class"}
VOID_HTML_TAGS = {"br"}
SAFE_HREF_RE = re.compile(r"^(?:mailto:|#|/(?!\/)|https://)", re.IGNORECASE)
PLACEHOLDER_RE = re.compile(r"\{([a-zA-Z0-9_]+)\}")
CJK_RE = re.compile(r"[\u4E00-\u9FFF]")
FORBIDDEN_LEAK_RE = re.compile(
    r"7533967|像素白板|點陣彩蛋|手感測驗室|pixel_board|dev_touch_lab|pixel\s+board|touch\s+lab",
    re.IGNORECASE,
)

# Expected native script presence checks for non-Latin locales.
SCRIPT_CHECKS: dict[str, tuple[str, re.Pattern[str]]] = {
    "zh-cn": ("Simplified Chinese", re.compile(r"[简隐私离线语言键盘设置]")),
    "ja": ("Japanese Kana", re.compile(r"[\u3040-\u30FF]")),
    "ko": ("Korean Hangul", re.compile(r"[\uAC00-\uD7AF]")),
    "th": ("Thai", re.compile(r"[\u0E00-\u0E7F]")),
    "my": ("Myanmar", re.compile(r"[\u1000-\u109F]")),
    "km": ("Khmer", re.compile(r"[\u1780-\u17FF]")),
    "lo": ("Lao", re.compile(r"[\u0E80-\u0EFF]")),
    "ru": ("Cyrillic", re.compile(r"[\u0400-\u04FF]")),
    "vi": ("Vietnamese diacritics", re.compile(r"[ăâđêôơưĂÂĐÊÔƠƯàáạảãèéẹẻẽìíịỉĩòóọỏõùúụủũỳýỵỷỹ]")),
}

# Allowed literal CJK characters inside non-Chinese locales (examples showing Chinese keyboard/OpenCC).
ALLOWED_NON_CJK_DEMO_KEYS = {
    "common.brand_html",
    "index.dict.lead",
    "index.hero.lead",
    "index.hero.mock_trad_simp",
    "index.features.opencc_desc",
    "index.features.zhuyin_desc",
    "index.features.dict_desc",
    "index.guide.q_half_tone_desc",
    "index.guide.q_ml_desc",
    "index.guide.q_lang_bar_path",
    "index.guide.q_auto_learn_desc",
    "index.guide.q_punct_desc",
    "index.guide.q_lang_bar_desc",
    "index.guide.q_zhuyin_strict_desc",
    "index.guide.q_bopomofo_alert_desc",
    "index.dict.auto_step1_chips",
    "index.dict.auto_step2_note",
    "index.dict.auto_step3_toast",
    "index.dict.auto_step3_note",
    "index.dict.auto_hold_toast1",
    "index.dict.auto_hold_toast2",
    "index.dict.auto_voice_note",
    "index.dict.manual_field_word",
    "index.dict.manual_field_bopomofo",
    "index.haptic.why_note",
    "index.haptic.test_note",
    "index.illus.toast_learn",
    "index.illus.toast_forget",
    "index.illus.toast_cand",
    "index.illus.toast_title",
    "index.illus.flick_up_label",
    "index.illus.flick_down_label",
    "index.illus.flick_swap_up",
    "index.illus.flick_swap_down",
    "index.illus.flick_note",
    "index.illus.t4_note",
    "index.illus.t5_row_brand",
    "index.illus.t5_radio_self",
    "index.illus.t5_ready_sub",
    "index.inputs.ml_asia_list",
    "index.inputs.ml_subtitle",
    "index.guide.step6_desc",
    "index.beta.banner_msg",
    "index.beta.step1_note",
    "terms.sec3_p",
}

SKIP_TEXT_TAGS = {"script", "style"}
VOID_DOC_TAGS = {"meta", "link", "img", "input", "br", "hr", "circle", "path", "rect", "line", "g"}


def parse_attr_spec(spec: str) -> list[tuple[str, str]]:
    out: list[tuple[str, str]] = []
    for entry in spec.split(";"):
        entry = entry.strip()
        if not entry or ":" not in entry:
            continue
        attr, key = entry.split(":", 1)
        attr, key = attr.strip(), key.strip()
        if attr and key:
            out.append((attr, key))
    return out


class DocI18nParser(HTMLParser):
    def __init__(self, filename: str) -> None:
        super().__init__(convert_charrefs=False)
        self.filename = filename
        self.extracted: dict[str, str] = {}
        self.used_keys: set[str] = set()
        self.html_keys: set[str] = set()
        self.untagged_cjk: list[tuple[int, str]] = []
        self.stack: list[dict[str, object]] = []
        self.capture_html: dict[str, object] | None = None
        self.capture_text: dict[str, object] | None = None
        self.duplicate_conflicts: list[str] = []

    def _record(self, key: str, value: str, is_html: bool = False) -> None:
        self.used_keys.add(key)
        if is_html:
            self.html_keys.add(key)
        clean = value.strip()
        if key in self.extracted and self.extracted[key] != clean:
            self.duplicate_conflicts.append(
                f"{self.filename}: conflicting values for key '{key}': {self.extracted[key][:40]!r} vs {clean[:40]!r}"
            )
        else:
            self.extracted[key] = clean

    def _in_skip_zone(self) -> bool:
        for frame in self.stack:
            if frame["tag"] in SKIP_TEXT_TAGS:
                return True
            if frame["keep"]:
                return True
            if frame["tag"] == "pre" and "license-text" in str(frame["cls"]):
                return True
            if frame["i18n_key"] is not None:
                return True
        return False

    def _check_untagged_cjk_attrs(self, attr_map: dict[str, str]) -> None:
        if self._in_skip_zone() or attr_map.get("data-i18n-keep") == "true":
            return
        i18n_attrs = {a.lower() for a, _ in parse_attr_spec(attr_map.get("data-i18n-attr", ""))}
        for attr_name in ("data-label", "aria-label", "title", "placeholder", "alt"):
            val = attr_map.get(attr_name, "")
            if val and CJK_RE.search(val) and attr_name not in i18n_attrs:
                self.untagged_cjk.append((self.getpos()[0], f"attr {attr_name}={val[:60]!r}"))

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        attr_map = {k.lower(): (v if v is not None else "") for k, v in attrs}
        if self.capture_html is not None:
            raw = self.get_starttag_text() or f"<{tag}>"
            self.capture_html["buf"].append(raw)  # type: ignore[union-attr]
            if tag not in VOID_DOC_TAGS:
                self.capture_html["depth"] = int(self.capture_html["depth"]) + 1  # type: ignore[arg-type]
            return
        if self.capture_text is not None:
            if tag not in VOID_DOC_TAGS:
                self.capture_text["depth"] = int(self.capture_text["depth"]) + 1  # type: ignore[arg-type]
            return

        if "data-i18n-attr" in attr_map:
            for attr_name, key in parse_attr_spec(attr_map["data-i18n-attr"]):
                val = html.unescape(attr_map.get(attr_name.lower(), ""))
                self._record(key, val, is_html=False)
        self._check_untagged_cjk_attrs(attr_map)

        keep = attr_map.get("data-i18n-keep") == "true"
        i18n_key = attr_map.get("data-i18n")
        i18n_html_key = attr_map.get("data-i18n-html")

        if tag not in VOID_DOC_TAGS:
            self.stack.append({
                "tag": tag,
                "cls": attr_map.get("class", ""),
                "keep": keep,
                "i18n_key": i18n_key or i18n_html_key,
            })
            if i18n_html_key:
                self.capture_html = {"key": i18n_html_key, "buf": [], "depth": 1}
            elif i18n_key:
                self.capture_text = {"key": i18n_key, "buf": [], "depth": 1}

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        attr_map = {k.lower(): (v if v is not None else "") for k, v in attrs}
        if self.capture_html is not None:
            self.capture_html["buf"].append(self.get_starttag_text() or f"<{tag} />")  # type: ignore[union-attr]
            return
        if "data-i18n-attr" in attr_map:
            for attr_name, key in parse_attr_spec(attr_map["data-i18n-attr"]):
                val = html.unescape(attr_map.get(attr_name.lower(), ""))
                self._record(key, val, is_html=False)
        self._check_untagged_cjk_attrs(attr_map)

    def handle_endtag(self, tag: str) -> None:
        if self.capture_html is not None:
            depth = int(self.capture_html["depth"]) - 1  # type: ignore[arg-type]
            if depth == 0:
                raw_html = "".join(self.capture_html["buf"])  # type: ignore[arg-type]
                self._record(str(self.capture_html["key"]), raw_html, is_html=True)
                self.capture_html = None
                if self.stack:
                    self.stack.pop()
            else:
                self.capture_html["depth"] = depth
                self.capture_html["buf"].append(f"</{tag}>")  # type: ignore[union-attr]
            return
        if self.capture_text is not None:
            depth = int(self.capture_text["depth"]) - 1  # type: ignore[arg-type]
            if depth == 0:
                raw_txt = html.unescape("".join(self.capture_text["buf"]))  # type: ignore[arg-type]
                self._record(str(self.capture_text["key"]), raw_txt, is_html=False)
                self.capture_text = None
                if self.stack:
                    self.stack.pop()
            else:
                self.capture_text["depth"] = depth
            return
        for idx in range(len(self.stack) - 1, -1, -1):
            if self.stack[idx]["tag"] == tag:
                del self.stack[idx:]
                break

    def handle_data(self, data: str) -> None:
        if self.capture_html is not None:
            self.capture_html["buf"].append(data)  # type: ignore[union-attr]
            return
        if self.capture_text is not None:
            self.capture_text["buf"].append(data)  # type: ignore[union-attr]
            return
        if not self._in_skip_zone() and CJK_RE.search(data):
            stripped = data.strip()
            if stripped:
                self.untagged_cjk.append((self.getpos()[0], stripped[:80]))

    def handle_entityref(self, name: str) -> None:
        ref = f"&{name};"
        if self.capture_html is not None:
            self.capture_html["buf"].append(ref)  # type: ignore[union-attr]
        elif self.capture_text is not None:
            self.capture_text["buf"].append(ref)  # type: ignore[union-attr]

    def handle_charref(self, name: str) -> None:
        ref = f"&#{name};"
        if self.capture_html is not None:
            self.capture_html["buf"].append(ref)  # type: ignore[union-attr]
        elif self.capture_text is not None:
            self.capture_text["buf"].append(ref)  # type: ignore[union-attr]


class SafeHtmlValidator(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.errors: list[str] = []
        self.open_tags: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        tl = tag.lower()
        if tl not in ALLOWED_HTML_TAGS:
            self.errors.append(f"disallowed tag <{tl}>")
        for name, val in attrs:
            nl = name.lower()
            if nl not in ALLOWED_HTML_ATTRS:
                self.errors.append(f"disallowed attr '{nl}' on <{tl}>")
            if nl == "href" and val and not SAFE_HREF_RE.match(val.strip()):
                self.errors.append(f"unsafe href '{val}'")
        if tl not in VOID_HTML_TAGS:
            self.open_tags.append(tl)

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        tl = tag.lower()
        if tl not in ALLOWED_HTML_TAGS:
            self.errors.append(f"disallowed tag <{tl}/>")

    def handle_endtag(self, tag: str) -> None:
        tl = tag.lower()
        if tl in VOID_HTML_TAGS:
            return
        if not self.open_tags or self.open_tags[-1] != tl:
            self.errors.append(f"mismatched closing tag </{tl}> (open={self.open_tags})")
        else:
            self.open_tags.pop()


def extract_js_keys() -> dict[str, str]:
    """Extracts i18n keys and default zh-TW fallbacks from web-site/app.js and web-site/i18n.js."""
    defaults: dict[str, str] = {}
    t_call_re = re.compile(r'i18nT\(\s*"([^"]+)"\s*(?:,\s*(?:\{[^{}]*\}|null))?\s*,\s*"((?:\\.|[^"\\])*)"\s*\)')
    app_js = (WEB_DIR / "app.js").read_text(encoding="utf-8")
    for m in t_call_re.finditer(app_js):
        key = m.group(1)
        fallback = bytes(m.group(2), "utf-8").decode("unicode_escape") if "\\" in m.group(2) else m.group(2)
        defaults[key] = fallback

    # Group labels and direct t() calls from i18n.js
    i18n_js = (WEB_DIR / "i18n.js").read_text(encoding="utf-8")
    grp_re = re.compile(r'key:\s*"(ui\.lang_group_[a-z]+)"\s*,\s*fallback:\s*"([^"]+)"')
    for m in grp_re.finditer(i18n_js):
        defaults[m.group(1)] = m.group(2)
    direct_t_re = re.compile(r'\bt\(\s*"(ui\.[a-z0-9_]+)"\s*,\s*(?:\{[^{}]*\}|null)\s*,\s*"((?:\\.|[^"\\])*)"\s*\)')
    for m in direct_t_re.finditer(i18n_js):
        key = m.group(1)
        fallback = bytes(m.group(2), "utf-8").decode("unicode_escape") if "\\" in m.group(2) else m.group(2)
        defaults[key] = fallback

    return defaults


def extract_app_version() -> str | None:
    i18n_js = (WEB_DIR / "i18n.js").read_text(encoding="utf-8")
    m = re.search(r'const\s+APP_VERSION\s*=\s*"(v\d+\.\d+\.\d+)"', i18n_js)
    return m.group(1) if m else None


def parse_all_html() -> tuple[dict[str, str], set[str], set[str], list[str], list[str]]:
    merged: dict[str, str] = {}
    used: set[str] = set()
    html_keys: set[str] = set()
    untagged: list[str] = []
    conflicts: list[str] = []
    for path in HTML_FILES:
        parser = DocI18nParser(path.name)
        parser.feed(path.read_text(encoding="utf-8"))
        for k, v in parser.extracted.items():
            if k in merged and merged[k] != v:
                conflicts.append(f"cross-file conflict for '{k}': {path.name}")
            merged[k] = v
        used.update(parser.used_keys)
        html_keys.update(parser.html_keys)
        conflicts.extend(parser.duplicate_conflicts)
        for lineno, snippet in parser.untagged_cjk:
            untagged.append(f"{path.name}:{lineno}: {snippet}")
    return merged, used, html_keys, untagged, conflicts


def validate_safe_html(value: str) -> list[str]:
    v = SafeHtmlValidator()
    v.feed(value)
    if v.open_tags:
        v.errors.append(f"unclosed tag(s): {v.open_tags}")
    return v.errors


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--extract-zh-tw", action="store_true", help="Write web-site/i18n/zh-tw.json from HTML + JS")
    ap.add_argument("--langs", default="", help="Comma-separated subset of locale slugs to validate")
    args = ap.parse_args()

    html_dict, html_used, html_keys, untagged, conflicts = parse_all_html()
    js_dict = extract_js_keys()

    # Combine deterministically
    extracted: dict[str, str] = {}
    for k in sorted(html_dict):
        extracted[k] = html_dict[k]
    for k in sorted(js_dict):
        if k not in extracted:
            extracted[k] = js_dict[k]

    if args.extract_zh_tw:
        I18N_DIR.mkdir(parents=True, exist_ok=True)
        out_path = I18N_DIR / "zh-tw.json"
        out_path.write_text(json.dumps(extracted, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"EXTRACTED {len(extracted)} keys -> {out_path.relative_to(ROOT)}")
        if untagged:
            print(f"WARNING: {len(untagged)} untagged CJK text node(s):")
            for item in untagged[:50]:
                print(f"  - {item}")
        if conflicts:
            print("CONFLICTS:")
            for c in conflicts:
                print(f"  - {c}")
            return 1
        return 0

    errors: list[str] = []
    errors.extend(conflicts)
    for item in untagged:
        errors.append(f"[untagged-cjk] {item}")

    # Check leak firewall on HTML + JS files
    for p in [*HTML_FILES, WEB_DIR / "app.js", WEB_DIR / "i18n.js"]:
        txt = p.read_text(encoding="utf-8")
        for m in FORBIDDEN_LEAK_RE.finditer(txt):
            errors.append(f"[dev-leak] {p.relative_to(ROOT)} matched {m.group(0)!r}")

    zh_path = I18N_DIR / "zh-tw.json"
    if not zh_path.is_file():
        print("FAIL: Missing web-site/i18n/zh-tw.json (run --extract-zh-tw first)")
        return 1
    zh_dict: dict[str, str] = json.loads(zh_path.read_text(encoding="utf-8"))
    expected_keys = set(zh_dict.keys())
    code_keys = html_used | set(js_dict.keys())

    missing_in_zh = sorted(code_keys - expected_keys)
    unused_in_zh = sorted(expected_keys - code_keys)
    for k in missing_in_zh:
        errors.append(f"[zh-missing] key '{k}' used in HTML/JS but absent in zh-tw.json")
    for k in unused_in_zh:
        errors.append(f"[zh-unused] key '{k}' in zh-tw.json but unused in HTML/JS")

    en_path = I18N_DIR / "en.json"
    en_dict: dict[str, str] = json.loads(en_path.read_text(encoding="utf-8")) if en_path.is_file() else {}
    app_version = extract_app_version()
    target_langs = [s.strip() for s in args.langs.split(",") if s.strip()] if args.langs else ALL_LANGS

    for slug in target_langs:
        lp = I18N_DIR / f"{slug}.json"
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
            zh_ph = sorted(PLACEHOLDER_RE.findall(zh_dict[k]))
            val_ph = sorted(PLACEHOLDER_RE.findall(val))
            if zh_ph != val_ph:
                errors.append(f"[{slug}] placeholder mismatch in '{k}': expected {zh_ph}, got {val_ph}")
            if k in html_keys:
                html_errs = validate_safe_html(val)
                for he in html_errs:
                    errors.append(f"[{slug}] unsafe HTML in '{k}': {he}")

        # Script sanity checks
        if slug in SCRIPT_CHECKS:
            label, pat = SCRIPT_CHECKS[slug]
            combined = " ".join(str(v) for v in data.values())
            matches = len(pat.findall(combined))
            if matches < 100:
                errors.append(f"[{slug}] too few {label} characters ({matches} < 100) — check translation completeness")

        # Hardcoded current version check (use {version} placeholder instead)
        if app_version:
            hardcoded_ver_keys = [k for k, v in data.items() if isinstance(v, str) and app_version in v]
            if hardcoded_ver_keys:
                errors.append(
                    f"[{slug}] hardcoded version '{app_version}' in {len(hardcoded_ver_keys)} key(s) "
                    f"(use {{version}}): {hardcoded_ver_keys[:10]}"
                )

        # Untranslated verbatim English residue threshold for non-English locales
        if slug != "en" and en_dict:
            same_en_keys = [
                k for k, v in data.items()
                if k in en_dict
                and not k.startswith("terms.lic_")
                and isinstance(v, str)
                and v == en_dict[k]
                and len(re.findall(r"[A-Za-z]", v)) >= 4
            ]
            if len(same_en_keys) > 22:
                errors.append(
                    f"[{slug}] too many verbatim-English keys ({len(same_en_keys)} > 22): {same_en_keys[:10]}"
                )

        # Bulk untranslated Chinese check for non-Chinese locales
        if slug not in {"zh-tw", "zh-cn", "ja"}:
            cjk_leak_keys = []
            for k, v in data.items():
                if k in ALLOWED_NON_CJK_DEMO_KEYS or not isinstance(v, str):
                    continue
                if len(CJK_RE.findall(v)) >= 2:
                    cjk_leak_keys.append(k)
            if cjk_leak_keys:
                errors.append(
                    f"[{slug}] untranslated CJK text in {len(cjk_leak_keys)} key(s): {cjk_leak_keys[:10]}"
                )

    if errors:
        print(f"FAIL: verify_web_i18n found {len(errors)} issue(s):")
        for e in errors[:80]:
            print(f"  - {e}")
        if len(errors) > 80:
            print(f"  ... and {len(errors) - 80} more")
        return 1

    print(
        f"PASS: web i18n verified ({len(target_langs)} locale(s), {len(expected_keys)} keys, "
        f"0 untagged CJK, 0 unsafe HTML, 0 placeholder mismatches, 0 dev leaks)."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
