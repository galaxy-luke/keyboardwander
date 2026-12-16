# Keyboard-Wander 雙平台純離線開源底座 AI 輸入法（專案根目錄）

> 🌟 **新 Session 開工請先讀這兩份核心檔案**：
> 1. **[MASTER-BLUEPRINT.md](./MASTER-BLUEPRINT.md)** —— **《終極完整企劃與工程總綱規劃書》（一檔全包最高施工藍圖）**
> 2. **[AGENTS.md](./AGENTS.md)** —— **AI 開發代理自動遵守的架構、記憶體、開源商用授權與零個資資安憲法**

---

## 📂 完整規格文件庫（`docs/`）

* **[00-Master-Proposal-and-Competitor-Comparison.md](./docs/00-Master-Proposal-and-Competitor-Comparison.md)**：商業決策總表、與「超注音／Gboard／SwiftKey」全方位比較矩陣、投入時間與成本評估。
* **[01-PRD-Product-Requirements.md](./docs/01-PRD-Product-Requirements.md)**：詳細產品需求規格書（雙端進程拓撲、注音/拼音雙核、離線語音/手寫/AI 潤飾與 `.langpack` 多國語言擴充介面）。
* **[02-Lexicon-Security-and-Compliance-Whitepaper.md](./docs/02-Lexicon-Security-and-Compliance-Whitepaper.md)**：開源商用合法性紅黑榜、零個資隔離架構、設定頁廣告與小費罐（App Store 4.4.1 / 3.1.1 & Google Play）一次過審指南。
* **[03-Operations-Admin-and-Hotfix-Architecture.md](./docs/03-Operations-Admin-and-Hotfix-Architecture.md)**：Cloudflare × GitHub 單人免顧主機維運後台、512-bit（`BLAKE3` / `SHA-512`）＋ NIST 抗量子雙簽章（`Ed25519 + ML-DSA-65`）更新核驗、合規秒級 Hotfix 與透明零個資 Debug 回報架構。

---

## 🏗️ 預留專案工程目錄結構

```text
Keyboard-Wander/
├── MASTER-BLUEPRINT.md                     # 一檔全包終極完整企劃與工程總綱規劃書
├── AGENTS.md                               # AI 代理開發、開源合規與零個資最高憲法
├── README.md                               # 專案導航首頁
├── docs/                                   # 00 ~ 03 四份專項深度規格書
├── core-engine/                            # [待建置] C++/Rust 跨平台核心 (McBopomofo + librime + OpenCC + SymSpell + SQLCipher + liboqs)
├── lexicon-pipeline/                       # [待建置] 合法商用詞庫清洗編譯與 512-bit 抗量子雙簽章打包工具
├── android-app/                            # [待建置] Android 原生客戶端 (零連網 :ime 鍵盤模組 + :app-settings 主設定中心)
├── ios-app/                                # [待建置] iOS 原生客戶端 (<40MB KeyboardExtension + 主宿主 App + WhisperKit)
└── admin-console/                          # [待建置] Cloudflare Pages/Workers/D1/R2 單人維運管理後台
```
