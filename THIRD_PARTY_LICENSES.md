# Third-Party Open-Source Licenses & Provenance Audit

All dependencies in FongKey are audited for **commercial use** (per `AGENTS.md` and `docs/02-Lexicon-Security-and-Compliance-Whitepaper.md`).
No `GPL`, `LGPL`, `CC BY-ND`, or `NC`/Research-only code, dictionaries, or model weights are permitted.

| Component | Source / Commit | License | Scope | Attribution / Notes |
| :--- | :--- | :--- | :--- | :--- |
| **McBopomofo Engine & Lexicon** | `openvanilla/McBopomofo` (`f7e5c1c`) | **MIT License** | `core-engine/`, `lexicon-pipeline/` | Copyright (c) The McBopomofo Authors / Lukhnos Liu. Core `gramambular2`, `Mandarin`, `ParselessLM`, and Taiwan `BPMFBase`/`phrase.occ` data. |
| **OpenCC** | `BYVoid/OpenCC` (`4a864b3`) | **Apache-2.0** | `core-engine/`, `lexicon-pipeline/` | Copyright Carbo Kuo and contributors. Static `libopencc` + pre-compiled `.ocd2` dictionaries. |
| **marisa-trie** (bundled via OpenCC) | `s-yata/marisa-trie` (v0.3.1) | **BSD-2-Clause** (dual-licensed; BSD-2-Clause selected) | `core-engine/` | Copyright Susumu Yata. |
| **English Frequency Dictionary** | `wolfgarbe/SymSpell` (`frequency_dictionary_en_82_765.txt`) | **MIT License** (derived from Google Books Ngram **CC BY 3.0** + SCOWL) | `lexicon-pipeline/` | Copyright Wolf Garbe (MIT); Google Books Ngram Corpus data licensed under CC BY 3.0. Compiled offline into clean custom MIT C++20 flat `mmap` lookup table (no `LGPL` C++ SymSpell ports used). |
| **sherpa-onnx (Android AAR)** | `k2-fsa/sherpa-onnx` | **Apache-2.0** | `android-app/:offline_ai` | Official prebuilt `arm64-v8a` Android AAR isolated strictly in `:offline_ai`. |
| **OpenAI Whisper weights** (`base`/`small` int8) | `openai/whisper` (ONNX quantized via `k2-fsa/sherpa-onnx`) | **MIT License** | Local side-load in Stage 0 (`:offline_ai`) | Copyright OpenAI. |
| **Silero VAD** (`silero_vad.onnx`) | `snakers4/silero-vad` (ONNX via `k2-fsa/sherpa-onnx`) | **MIT License** | `android-app/:app` assets (`:offline_ai`) | Copyright Silero Team. Neural human-speech vs background-noise filtering. |
| **Han Ideographs Stroke Order** (`order.tsv`) | `takushun-wu/han-ideographs-stroke-order` | **CC0-1.0 Universal (Public Domain)** | `lexicon-pipeline/`, `android-app/:app` assets (`:ime`) | Public-domain 29k+ CJK 5-stroke sequence database ranked with MIT McBopomofo Taiwan unigram frequencies into `fk_stroke.txt`. |
| **Google ML Kit Digital Ink Recognition** | `com.google.mlkit:digital-ink-recognition:18.1.0` | **Google ML Kit Terms of Service** (free commercial offline SDK) | `android-app/:offline_ai` | Strictly isolated in `:offline_ai` process; all bundled Google Clearcut (`datatransport-cct`) telemetry components stripped via manifest `tools:node="remove"` and enforced by Gate 4A. |
| **Google ML Kit On-Device Translation** | `com.google.mlkit:translate:17.0.3` | **Google ML Kit Terms of Service** (free commercial offline SDK) | `android-app/:offline_ai` | Strictly isolated in `:offline_ai` process for 100% offline live bilingual translation after user-triggered model download; zero Clearcut telemetry (enforced by Gate 4A). |
| **SQLCipher Community Edition (Android)** | `net.zetetic:sqlcipher-android:4.6.1` | **BSD-style License** | `android-app/:ipc-contract` (`:ime`, `:app-settings`) | Copyright (c) 2008-2024, Zetetic LLC. AES-256-CBC + HMAC-SHA512 encrypted local `UserDb` (`fk_user.db`) in CE storage with StrongBox/TEE hardware-wrapped key. |
| **libsodium** | `jedisct1/libsodium` (`1.0.20-RELEASE`, `9511c98`) | **ISC License** | `core-engine/`, `android-app/:core-ffi` | Copyright (c) 2013-2024 Frank Denis. Static native Argon2id + XChaCha20-Poly1305 (`.fongkeybak` zero-account encrypted backup) and Ed25519 signature verification. |
