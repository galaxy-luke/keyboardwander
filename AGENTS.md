# AGENTS.md — Project Architecture, Licensing & Zero-PII Security Constitution

When working in this repository (`Keyboard-Wander`), you MUST read `MASTER-BLUEPRINT.md` and `docs/05-Android-Closed-Beta-Baseline-and-Guardrails.md` first, and enforce the following non-negotiable rules across every file, script, dependency, and architectural decision:

## 1. Documentation Source of Truth
- **`MASTER-BLUEPRINT.md`**: Single master blueprint consolidating product positioning, competitor benchmarks (ChaoZhuyin / Gboard / SwiftKey), approved open-source stack, full V1.0 feature checklist, post-quantum security architecture, admin console, and Stage 0–3 roadmap.
- **`docs/05-Android-Closed-Beta-Baseline-and-Guardrails.md`**: **Android Closed-Beta engineering baseline (`v1.5.77 / versionCode 156 / Prefs schema 33`, `kw.multilingual=false` default compile-time fuse for staged multilingual rollout), exact dependency/version matrix, 3-process architecture, Play Billing 9.2.1 IAP specs, data asset inventory, Gate 4 enforcement rules, historical bug/conflict regression ledger (`v0.6.1 → v1.5.77`), and pre-submission checklist — MUST be consulted before submitting any new feature or bugfix.**
- **`docs/00-Master-Proposal-and-Competitor-Comparison.md`**: Executive decision & competitor comparison matrix.
- **`docs/01-PRD-Product-Requirements.md`**: Detailed functional specs, iOS/Android dual-process memory budgets, and `.langpack` plugin schema.
- **`docs/02-Lexicon-Security-and-Compliance-Whitepaper.md`**: Open-source license audit, zero-PII guarantees, and App Store (4.4.1 / 3.1.1) & Google Play review checklists.
- **`docs/03-Operations-Admin-and-Hotfix-Architecture.md`**: Cloudflare/GitHub serverless admin console, `BLAKE3` + `SHA-512` hashing, `Ed25519` + NIST `ML-DSA-65` hybrid post-quantum signing, declarative hotfixes, and user-inspected zero-PII debug reports.
- **`docs/04-Google-Play-Store-Listing.md`**: Google Play store listing copy, Data Safety declaration rules, Play Billing consumable tip SKUs, and Release keystore/AAB build commands.

## 2. Hard Architectural & Memory Invariants
1. **Native Keyboard UI + Shared C++/Rust Core ONLY**: Never use Flutter or React Native for the keyboard extension UI (`UIInputViewController` on iOS / `InputMethodService` on Android).
2. **iOS 40MB Memory Ceiling & `hasFullAccess == false` Guarantee**:
   - Total iOS Keyboard Extension `phys_footprint` MUST stay `<= 32 MB` nominal and `<= 40 MB` peak (including single-thread handwriting).
   - Static dictionaries MUST live in an IPA shared `Embedded Framework` and be loaded via read-only `mmap`.
   - When `hasFullAccess == false`, Zhuyin (`McBopomofoCore`), Pinyin (`librime`), English typo correction (`SymSpell`), and Trad/Simp conversion (`OpenCC`) MUST function 100% offline without nagging popups.
3. **Android Direct Boot (`BFU`) Safety**:
   - `InputMethodService` MUST declare `android:directBootAware="true"`, loading static `mmap` dictionaries from Device-Protected (`DE`) storage in `🔒 Offline Armor Mode` before first unlock, and mounting `CE` `SQLCipher` user dictionaries only after `ACTION_USER_UNLOCKED`.

## 3. Zero-PII, Air-Gapped Keyboard & Cryptography Rules
1. **Air-Gapped Keyboard Binary**: The keyboard targets (`KeyboardExtension` / `:ime`) MUST NOT link any networking client, advertising SDK (`GoogleMobileAds`), in-app purchase SDK (`StoreKit` / Play Billing), or third-party analytics/telemetry SDK. All monetization (AdMob with `npa=1` + Consumable IAP Tip Jar) and package downloads live exclusively inside the Main Container App's Settings UI.
2. **Zero API Keys & Zero Cloud Text Servers**: Never prompt users for AI API keys and never transmit user keystrokes, audio, handwriting strokes, or dictionaries to any server. All built-in offline voice recognition (`WhisperKit` / `sherpa-onnx` with `Zipformer` + `Whisper`) runs 100% on-device offline.
3. **Bank-Grade + Post-Quantum Security**:
   - Replace `librime`'s default plaintext `LevelDB` user dictionary with a custom `rime::Db` backed by **`SQLCipher` (AES-256)**; disable all `.userdb.txt` plaintext snapshots and set `android:allowBackup="false"`.
   - Verify all downloadable `.langpack`, `.dictpatch`, and offline AI model packages with **512-bit `BLAKE3` / `SHA-512`** AND a **hybrid signature (`libsodium Ed25519` + `liboqs ML-DSA-65` FIPS 204)**.

## 4. Open-Source Commercial Licensing Guardrails
Ad-supported and Tip-Jar-supported apps constitute **Commercial Use**.
- **ALLOWED (Permissive)**: `MIT` (`McBopomofo`, `SymSpell`, `whisper.cpp`, `WhisperKit`, OpenAI `Whisper` weights, `Silero VAD`, `liboqs`), `BSD` (`librime`, `marisa-trie`, `SQLCipher`, `Mozc`), `ISC` (`libsodium`), `Apache-2.0` (`OpenCC`, `AOSP LatinIME`, `FlorisBoard`, `sherpa-onnx`, `Zipformer`, `BLAKE3`), `Unicode License v3` (`Unihan`), and `Google ML Kit Digital Ink Recognition` SDK.
- **FORBIDDEN**: Any `GPL` code/lexicon (`rime-ice` 霧凇拼音, `HeliBoard`), modified/converted `CC BY-ND` dictionaries (Taiwan MoE / Moedict raw definitions), or `NC` / Research-only model weights.
- **Pixel Board Packaging Default**: Unless the user explicitly requests otherwise for private local testing, **ALWAYS** bundle ONLY `safety_tier = 'safe'` items (`shared/pixel-board/packs/safe-v1.kwpixel.json`) into the App and NEVER commit `warn`/`risk` brand or IP packs to the public repository.
