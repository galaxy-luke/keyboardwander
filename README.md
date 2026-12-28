# Keyboard-Wander 雙平台純離線開源底座 AI 輸入法（專案根目錄）

> 🌟 **新 Session 開工請先讀這三份核心檔案**：
> 1. **[MASTER-BLUEPRINT.md](./MASTER-BLUEPRINT.md)** —— **《終極完整企劃與工程總綱規劃書》（一檔全包最高施工藍圖）**
> 2. **[AGENTS.md](./AGENTS.md)** —— **AI 開發代理自動遵守的架構、記憶體、開源商用授權與零個資資安憲法**
> 3. **[05-Android-Closed-Beta-Baseline-and-Guardrails.md](./docs/05-Android-Closed-Beta-Baseline-and-Guardrails.md)** —— **Android 封測基線（`v1.5.60 / 139 / Prefs schema 28`）、版本依賴矩陣、內購與資料清冊、歷史 Bug 防復發守則與提交前檢查清單**

---

## 📂 完整規格文件庫（`docs/`）

* **[00-Master-Proposal-and-Competitor-Comparison.md](./docs/00-Master-Proposal-and-Competitor-Comparison.md)**：商業決策總表、與「超注音／Gboard／SwiftKey」全方位比較矩陣、投入時間與成本評估。
* **[01-PRD-Product-Requirements.md](./docs/01-PRD-Product-Requirements.md)**：詳細產品需求規格書（雙端進程拓撲、注音/拼音雙核、離線語音/手寫與 `.langpack` 多國語言擴充介面）。
* **[02-Lexicon-Security-and-Compliance-Whitepaper.md](./docs/02-Lexicon-Security-and-Compliance-Whitepaper.md)**：開源商用合法性紅黑榜、零個資隔離架構、設定頁廣告與小費罐（App Store 4.4.1 / 3.1.1 & Google Play）一次過審指南。
* **[03-Operations-Admin-and-Hotfix-Architecture.md](./docs/03-Operations-Admin-and-Hotfix-Architecture.md)**：Cloudflare × GitHub 單人免顧主機維運後台、512-bit（`BLAKE3` / `SHA-512`）＋ NIST 抗量子雙簽章（`Ed25519 + ML-DSA-65`）更新核驗、合規秒級 Hotfix 與透明零個資 Debug 回報架構。
* **[04-Google-Play-Store-Listing.md](./docs/04-Google-Play-Store-Listing.md)**：Google Play 雙語商店文案、Data Safety 填答指南、Play Billing 贊助商品 ID 與 Release 簽章／打包指令。
* **[05-Android-Closed-Beta-Baseline-and-Guardrails.md](./docs/05-Android-Closed-Beta-Baseline-and-Guardrails.md)**：Android 封測期百科級工程基線（版本矩陣、三行程與 Play Billing 9.2.1 規格、資料與功能清冊、Gate 4 規範、`v0.6.1 → v1.3.11` 歷史 Bug 與衝突防復發守則、提交前核對表）。
* **`docs/designs/`**：功能深度設計文件（含已實作之 [basic_advanced_settings_and_voice_ui.md](./docs/designs/basic_advanced_settings_and_voice_ui.md)、[stage0_core_and_verification.md](./docs/designs/stage0_core_and_verification.md)，以及規劃中之 V1.1 [zhuyin_transposition_and_segment_editing.md](./docs/designs/zhuyin_transposition_and_segment_editing.md)）。

---

## 🏗️ 專案工程目錄結構（Android 封測階段現況）

```text
Keyboard-Wander/
├── MASTER-BLUEPRINT.md                     # 一檔全包終極完整企劃與工程總綱規劃書
├── AGENTS.md                               # AI 代理開發、開源合規與零個資最高憲法
├── DESIGN.md                               # 22 套主題 WCAG AA 色票與原生圖示設計系統
├── README.md                               # 專案導航首頁
├── docs/                                   # 00 ~ 05 專項規格書、Play 上架包與 designs/ 設計稿
├── core-engine/                            # [已建置 / PC Gate 通過] C++20 跨平台核心 (McBopomofo + 零拷貝 PinyinEngine + SymSpell + OpenCC + libsodium + BLAKE3 + liboqs ML-DSA-65)
├── lexicon-pipeline/                       # [已建置] 合法商用詞庫編譯與 .fkdict / OpenCC / Silero VAD 輸出管線
├── android-app/                            # [已建置 / Android 封測 v1.3.11 (56)] 7 模組三行程架構 (:app / :ime / :core-ffi / :ipc-contract / :offline_ai / :sherpa-onnx-prebuilt / :app-settings)
├── ios-app/                                # [Stage 2 待建置] iOS 原生客戶端 (<=40MB KeyboardExtension + 主宿主 App + WhisperKit)
├── admin-console/                          # [已建置] Cloudflare Workers / Pages / D1 / R2 + Zero Trust 單人維運後台
├── web-site/                               # [已建置] keyboardwander.kiliancraft.com 官網、隱私政策、授權聲明與 app-ads.txt 預留
├── store-assets/                           # [已建置] Zen Seal 圖示、Feature Graphic 與 7 張 Google Play 商店截圖
├── tools/                                  # [已建置] fk_signer.cpp (Ed25519 + ML-DSA-65 離線簽章工具)
└── scripts/                                # [已建置] 實機門禁稽核 (verify_device_gates.ps1)、模型推檔與第三方建置腳本
```
