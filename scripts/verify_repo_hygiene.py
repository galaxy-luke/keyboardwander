#!/usr/bin/env python3
"""
Cross-platform Repository Hygiene & Compliance Gate (zero external dependencies).

Enforces:
  1. Byte-for-byte SHA-256 sync across all 3 THIRD-PARTY-NOTICES.txt copies.
  2. Version sync between android-app/*/build.gradle.kts dependencies and THIRD_PARTY_LICENSES.md.
  3. Permissive commercial-use license firewall on Gradle/CMake deps & THIRD_PARTY_LICENSES.md table
     (blocks GPL, LGPL, AGPL, CC BY-ND, CC BY-SA, CC BY-NC).
  4. Android ART ICU4C regex compatibility across all Kotlin/Java main sources
     (blocks (?U) / (?...U flags and backslash-escaped non-ASCII chars, preventing v1.4.9 crashes).
"""

from __future__ import annotations

import hashlib
import os
import pathlib
import re
import sys

PRUNE_DIRS = {".git", ".gradle", ".cxx", "build", "intermediates", "generated", "node_modules"}


def walk_android_files(root_dir: pathlib.Path, *, filenames: set[str] | None = None, exts: tuple[str, ...] = ()) -> list[pathlib.Path]:
    found: list[pathlib.Path] = []
    for cur, dirs, files in os.walk(root_dir):
        dirs[:] = sorted(d for d in dirs if d not in PRUNE_DIRS)
        for name in sorted(files):
            if filenames is not None and name in filenames:
                found.append(pathlib.Path(cur) / name)
            elif exts and name.endswith(exts):
                found.append(pathlib.Path(cur) / name)
    return found

ROOT = pathlib.Path(__file__).resolve().parent.parent

NOTICE_FILES = [
    ROOT / "THIRD-PARTY-NOTICES.txt",
    ROOT / "android-app" / "app" / "src" / "main" / "assets" / "notices" / "THIRD-PARTY-NOTICES.txt",
    ROOT / "web-site" / "THIRD-PARTY-NOTICES.txt",
]

TRACKED_MAVEN_DEPS = [
    "net.zetetic:sqlcipher-android",
    "androidx.sqlite:sqlite",
    "com.android.billingclient:billing",
    "com.google.mlkit:digital-ink-recognition",
    "com.google.mlkit:translate",
    "com.google.mlkit:common",
    "androidx.work:work-runtime",
]

BANNED_DEP_PATTERNS = [
    r"\brime-ice\b",
    r"\bheliboard\b",
    r"\blibrime-lua\b",
]

BANNED_LICENSE_RE = re.compile(
    r"\b(?:AGPL|LGPL|GPL-?[23]|GPLv[23]|CC[\s\-]BY[\s\-]ND|CC[\s\-]BY[\s\-]SA|CC[\s\-]BY[\s\-]NC)\b",
    re.IGNORECASE,
)

FORBIDDEN_PIXEL_PACK_IDS = {
    "lich_helm", "frostmourne", "azure_eyes",
    "nvidia_logo", "amd_logo", "gemini_logo", "claude_logo", "chatgpt_logo", "tsmc_logo",
    "btc_logo", "eth_logo", "ada_logo", "zelda_triforce",
}

ICU_U_FLAG_RE = re.compile(r"\(\?[a-zA-Z]*U")

# Matches Regex("""..."""), Regex("..."), Regex(pattern = "..."), "...".toRegex(), or Pattern.compile("...") in Kotlin/Java.
RAW_REGEX_CALL_RE = re.compile(r'(?:Regex\s*\(\s*(?:pattern\s*=\s*)?|Pattern\.compile\s*\(\s*)"""(.*?)"""', re.DOTALL)
STD_REGEX_CALL_RE = re.compile(r'(?:Regex\s*\(\s*(?:pattern\s*=\s*)?|Pattern\.compile\s*\(\s*)"((?:\\.|[^"\\])*)"')
DOT_TO_REGEX_RAW_RE = re.compile(r'"""(.*?)"""\s*\.toRegex\s*\(', re.DOTALL)
DOT_TO_REGEX_STD_RE = re.compile(r'"((?:\\.|[^"\\])*)"\s*\.toRegex\s*\(')
UNICODE_CLASS_FLAG_RE = re.compile(r'\bUNICODE_CHARACTER_CLASS\b')
LINE_COMMENT_RE = re.compile(r'//.*$')


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def check_notices_sync(errors: list[str]) -> None:
    hashes: dict[pathlib.Path, str] = {}
    for p in NOTICE_FILES:
        if not p.is_file():
            errors.append(f"[notices] Missing required file: {p.relative_to(ROOT)}")
            continue
        hashes[p] = sha256_file(p)
    if len(set(hashes.values())) > 1:
        detail = "; ".join(f"{p.relative_to(ROOT)}={h[:12]}" for p, h in hashes.items())
        errors.append(f"[notices] THIRD-PARTY-NOTICES.txt copies out of sync: {detail}")


def check_maven_and_licenses(errors: list[str]) -> None:
    lic_path = ROOT / "THIRD_PARTY_LICENSES.md"
    if not lic_path.is_file():
        errors.append("[license] Missing THIRD_PARTY_LICENSES.md")
        return
    lic_text = lic_path.read_text(encoding="utf-8")

    # 1. Verify license column in Markdown table rows contains no forbidden SPDX/license terms.
    for lineno, line in enumerate(lic_text.splitlines(), start=1):
        if line.startswith("| **"):
            cols = [c.strip() for c in line.strip("|").split("|")]
            if len(cols) >= 3:
                license_col = cols[2]
                m = BANNED_LICENSE_RE.search(license_col)
                if m:
                    errors.append(
                        f"[license] Forbidden license '{m.group(0)}' in THIRD_PARTY_LICENSES.md:{lineno} ({cols[0]})"
                    )

    # 2. Extract declared Maven dependencies from all android-app/*/build.gradle.kts files.
    declared: dict[str, set[str]] = {}
    coord_re = re.compile(r'["\']([A-Za-z0-9_.\-]+:[A-Za-z0-9_.\-]+):([0-9][A-Za-z0-9_.\-]*)["\']')
    for gradle_file in walk_android_files(ROOT / "android-app", filenames={"build.gradle.kts"}):
        text = gradle_file.read_text(encoding="utf-8")
        for pat in BANNED_DEP_PATTERNS:
            if re.search(pat, text, re.IGNORECASE):
                errors.append(f"[deps] Banned dependency pattern '{pat}' in {gradle_file.relative_to(ROOT)}")
        for coord, ver in coord_re.findall(text):
            if coord in TRACKED_MAVEN_DEPS:
                declared.setdefault(coord, set()).add(ver)

    for coord in TRACKED_MAVEN_DEPS:
        versions = declared.get(coord)
        if not versions:
            errors.append(f"[deps] Tracked dependency not found in build.gradle.kts: {coord}")
            continue
        for ver in sorted(versions):
            expected = f"{coord}:{ver}"
            if expected not in lic_text:
                errors.append(
                    f"[license-drift] '{expected}' missing from THIRD_PARTY_LICENSES.md"
                )
            # Flag stale version strings for the same coordinate.
            for found_ver in re.findall(rf"{re.escape(coord)}:([0-9][A-Za-z0-9_.\-]*)", lic_text):
                if found_ver not in versions:
                    errors.append(
                        f"[license-drift] Stale '{coord}:{found_ver}' in THIRD_PARTY_LICENSES.md "
                        f"(Gradle declares {sorted(versions)})"
                    )

    # 3. Scan CMakeLists.txt for banned deps.
    cmake_file = ROOT / "core-engine" / "CMakeLists.txt"
    if cmake_file.is_file():
        cmake_text = cmake_file.read_text(encoding="utf-8")
        for pat in BANNED_DEP_PATTERNS:
            if re.search(pat, cmake_text, re.IGNORECASE):
                errors.append(f"[cmake] Banned dependency pattern '{pat}' in core-engine/CMakeLists.txt")


def validate_regex_pattern(pattern: str, src_rel: pathlib.Path, lineno: int, raw: bool, errors: list[str]) -> None:
    if "(?U)" in pattern or ICU_U_FLAG_RE.search(pattern):
        errors.append(
            f"[icu-regex] Android ICU4C rejects (?U) flag in {src_rel}:{lineno}: {pattern!r}"
        )
    i = 0
    n = len(pattern)
    while i < n - 1:
        if pattern[i] == "\\":
            nxt = pattern[i + 1]
            # In non-raw Java/Kotlin strings, double backslash represents a single regex backslash.
            if not raw and nxt == "\\" and i + 2 < n:
                after = pattern[i + 2]
                if ord(after) >= 0x80:
                    errors.append(
                        f"[icu-regex] Backslash-escaped non-ASCII char \\\\{after} in {src_rel}:{lineno}"
                    )
                i += 3
                continue
            if ord(nxt) >= 0x80:
                errors.append(
                    f"[icu-regex] Backslash-escaped non-ASCII char \\{nxt} in {src_rel}:{lineno}"
                )
            i += 2
            continue
        i += 1


def check_icu_regexes(errors: list[str]) -> int:
    scanned_files = 0
    scanned_regexes = 0
    for src in walk_android_files(ROOT / "android-app", exts=(".kt", ".java")):
        parts = src.parts
        if "src" not in parts or "main" not in parts:
            continue
        scanned_files += 1
        raw_text = src.read_text(encoding="utf-8")
        # Strip // line comments while preserving line count and string literals containing http://
        text_lines = []
        for line in raw_text.splitlines():
            stripped = line.lstrip()
            if stripped.startswith("//"):
                text_lines.append("")
            else:
                text_lines.append(line)
        text = "\n".join(text_lines)
        rel = src.relative_to(ROOT)

        if UNICODE_CLASS_FLAG_RE.search(text):
            for idx, ln in enumerate(text_lines, start=1):
                if UNICODE_CLASS_FLAG_RE.search(ln):
                    errors.append(f"[icu-regex] Pattern.UNICODE_CHARACTER_CLASS unsupported on Android ICU4C in {rel}:{idx}")

        raw_spans: list[tuple[int, int]] = []
        for pat_re in (RAW_REGEX_CALL_RE, DOT_TO_REGEX_RAW_RE):
            for m in pat_re.finditer(text):
                raw_spans.append((m.start(), m.end()))
                lineno = text.count("\n", 0, m.start()) + 1
                scanned_regexes += 1
                validate_regex_pattern(m.group(1), rel, lineno, raw=True, errors=errors)

        for pat_re in (STD_REGEX_CALL_RE, DOT_TO_REGEX_STD_RE):
            for m in pat_re.finditer(text):
                if any(s <= m.start() < e for s, e in raw_spans):
                    continue
                lineno = text.count("\n", 0, m.start()) + 1
                scanned_regexes += 1
                validate_regex_pattern(m.group(1), rel, lineno, raw=False, errors=errors)

    return scanned_regexes


def check_tracked_pixel_packs(errors: list[str]) -> int:
    import json
    import subprocess

    packs_dir = ROOT / "shared" / "pixel-board" / "packs"
    if not packs_dir.is_dir():
        return 0
    try:
        res = subprocess.run(
            ["git", "ls-files", "--", "shared/pixel-board/packs"],
            cwd=str(ROOT),
            capture_output=True,
            text=True,
            check=True,
        )
        candidates = [ROOT / ln.strip() for ln in res.stdout.splitlines() if ln.strip().endswith(".json")]
    except Exception:
        candidates = sorted(packs_dir.glob("*.json"))
    checked = 0
    for pf in candidates:
        if not pf.is_file():
            continue
        checked += 1
        try:
            data = json.loads(pf.read_text(encoding="utf-8"))
        except Exception as exc:
            errors.append(f"[pixel-pack] Invalid JSON in {pf.relative_to(ROOT)}: {exc}")
            continue
        for item in data.get("items") or []:
            item_id = item.get("id")
            if item_id in FORBIDDEN_PIXEL_PACK_IDS:
                errors.append(
                    f"[pixel-pack] Forbidden warn/risk item '{item_id}' in public pack {pf.relative_to(ROOT)}"
                )
    return checked


def main() -> int:
    errors: list[str] = []
    check_notices_sync(errors)
    check_maven_and_licenses(errors)
    regex_count = check_icu_regexes(errors)
    pack_count = check_tracked_pixel_packs(errors)

    if errors:
        print("FAIL: verify_repo_hygiene found issues:")
        for e in errors:
            print(f"  - {e}")
        return 1

    print(
        f"PASS: notices synced (3/3), {len(TRACKED_MAVEN_DEPS)} tracked deps & license table clean, "
        f"{regex_count} main-source regex literal(s) Android-ICU4C-safe, {pack_count} public pixel pack(s) IP-safe."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
