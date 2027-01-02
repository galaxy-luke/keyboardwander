# `dkaraush/tinyasr` 深度技術、授權、多語系與 App 整合併合評估報告

> **文件日期**：`2027-01-02`  
> **評估對象**：[`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr)（Commit `82df8aa`, `tinyasr_version() = 10`）與 [`TelegramMessenger/TinyASR`](https://huggingface.co/TelegramMessenger/TinyASR)（HuggingFace 權重與 Float32 Checkpoints）  
> **對齊基線**：Keyboard-Wander Android `v1.5.87 / versionCode 166 / Prefs schema 36`（[AGENTS.md](../../AGENTS.md)、[docs/02](../02-Lexicon-Security-and-Compliance-Whitepaper.md)、[docs/05](../05-Android-Closed-Beta-Baseline-and-Guardrails.md)）  
> **研究性質**：純一手原始碼、設定檔、詞表與二進位實查分析（未異動任何既有程式碼）

---

## 一、執行摘要與總結論（Executive Verdict）

| 評估面向 | 結論評級 | 一手實查關鍵依據 |
| :--- | :---: | :--- |
| **商業授權與合規** | **🟢 100% 綠燈可商用** | 推論程式碼與全部 40 份模型權重皆為 **Apache-2.0**；`Cargo.toml` **`[dependencies]` 全空**（零第三方 Rust crate 傳染鏈）；Silero VAD v5/v6 為 **MIT**；`tinylid` 衍生自 Whisper-tiny（**MIT**）並以 Apache-2.0 釋出；主要訓練語料 YODAS v3 為 **CC BY 3.0**（非 NC／ND／SA）。 |
| **物理隔離與資安（Gate 4）** | **🟢 極高度相容（須補 2 處護欄）** | 原始碼 `#![deny(unsafe_code)]`、**0 個 `std::net`／socket／HTTP／`dlopen`/`dlsym`**（完美過 Gate 4C2）。唯須補兩項：(1) 上游 `models.json` **無雜湊與簽章**，嚴禁直連；採**零 R2 儲存、HuggingFace 不可變 Commit SHA 直載**（`688bb321efd4609a4ff1378647faba0a6ce4e48e`），並於本機 `TinyAsrCatalog` 釘死 `expectedBytes` + `SHA-512` + `BLAKE3-512`；(2) `Session`/`Transcription` 須補 `Drop` 覆零以滿足 PCM 零殘留。 |
| **多語系覆蓋度** | **🟢 覆蓋我方 18 / 19 語（+ 粵語）** | 覆蓋繁中、簡中、英、日、韓、越、泰、寮、印、馬、緬、高棉、西、法、德、葡、義、俄及粵語，單包僅 **`28.7–37.9 MiB`**、RAM 約 **`~100–120 MiB`**。**唯二缺口**：缺 **菲律賓文（`fil`/`tl`）** 與 **台語（`nan`）**。 |
| **中英混說（Code-Switching）** | **🟡 須實測，不宜立即取代 `X-ASR`** | 實查 `zh/tokens.json`（14,368 tokens）發現 `zh-Hans`/`zh-Hant` 共用 7,168 詞表，但其中僅含 **178 個零碎拉丁 BPE 片段**，且引擎強制「**單次辨識單一語言**」。台灣重度中英混說與台語表現預期弱於專訓的 `X-ASR`（168 MB）與 `Qwen3-ASR`（941 MB）。 |
| **APK 與記憶體瘦身潛力** | **🟢 極大（長期可省 ~28 MB / ABI）** | 我方現行 `sherpa-onnx` + `onnxruntime` 在單一 ABI 佔 **`29.2 MB`**（`libonnxruntime.so` 22.25 MB + `libsherpa-onnx-jni.so` 6.96 MB）；`tinyasr` 預估僅 **`~0.8–1.2 MB / ABI`**（減肥 ~96%），RAM 由 350 MB–1.5 GB 降至 `~100–120 MiB`。 |
| **建議整合策略** | **✅ 方案 A：分階段並存併合** | **Phase 1** 於 `:offline_ai` 並存接入 `tinyasr`（`VOICE_TINYASR = 5`），立即讓 15 國亞歐鍵盤（18/19 語）全面擁有 100% 離線輕量語音＋低階機 35.5 MB 中文／粵語包；保留 `X-ASR`（中英主力）與 `Qwen3-ASR`（台語旗艦）。待台灣口音／混說實測達標後，再於 **Phase 2** 評估是否取代 `sherpa-onnx` 全面瘦身。 |

---

## 二、專案與模型架構深度解析（一手原始碼實查）

### 2.1 專案背景與活躍度
- **來源**：GitHub [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr)（16,296 stars，主要作者 Dmytro Karaush），權重與 Float32 訓練檢查點由 Telegram 官方 HuggingFace 組織 [`TelegramMessenger/TinyASR`](https://huggingface.co/TelegramMessenger/TinyASR) 託管。
- **版本與節奏**：截至 `2027-01-01`，最新穩定 API 版本為 `tinyasr_version() = 10`（Commit `82df8aa`），近一週持續合併社群 PR 修復串流首字丟失、長停頓截斷與 Zapformer 邊界幀等實務問題，活躍度高。

### 2.2 核心引擎與模型家族
`tinyasr` 並非包殼 ONNX Runtime，而是作者以**純 Rust（Edition 2024，`[dependencies]` 為空）**從頭手寫的推論引擎，涵蓋以下四大元件：

1. **雙世代語音模型（`.tzf.gz`，38 個語言包覆蓋 75 語）**：
   - **Zipformer2 + TDT/LSTM（TZF3–TZF6）**：較早期語言包（如 `zh.tzf.gz` 為 `TZF6`、`en-ru-uk.tzf.gz`、`en-es-it-pt.tzf.gz`、`en-km.tzf.gz` 為 `TZF3`），6 層 stack、encoder 維度 `192→256→384→512→384→256`，搭配 stateless RNN-T / TDT decoder 與 joiner。
   - **Zapformer v10 c6（TZF7 `arch=1`）**：較新語言包（如 `ja.tzf.gz`、`yue.tzf.gz` 等），4 層 stack（`256→384→512→384`）搭配 2 層 causal gated Conv1d decoder（`dec_conv2_k=4`）。
   - **量化格式**：主體權重採 **INT4 group-64**（`all=4g64`），joiner / decoder / embed 採 **INT8**，單包下載約 `28.7–37.9 MiB`（gzip 壓縮），載入 RAM 約 **`100–120 MiB`**。
   - **串流載入（`tinyasr_load_file`）**：`src/model.rs` 的 `Source::File` 逐張量從磁碟讀取並直接打包，**不會同時在 RAM 中保留整份未解壓 `.tzf` 原始 buffer 與打包權重**，有效避免載入瞬間 OOM 峰值。
   - **雙階段辨識（`Session`）**：同一份權重同時驅動 **即時串流（320 ms chunk, greedy）** 與 **全脈絡二輪重解碼（beam=4）**；說話時即時輸出 `partial`（`open` + `tail`），停頓或每 `0.32 s` 以完整上下文重算修正並送出不可變 `commit` 詞句（含標點、大小寫、詞級時間戳與 `join` 空格規則）。
2. **純 Rust 內建 Silero VAD v5/v6 執行器（`src/vad.rs` + `src/onnx.rs`）**：
   - 不依賴 `libonnxruntime.so`！內建 9 KB 迷你 ONNX 解析器直接讀取 `silero_vad.onnx`（v5 或 v6）並以自研 SIMD GEMM 執行 STFT + 4 層 Conv + LSTM(128)。
   - **⚠️ 重要實查不相容點**：實測我方現有 [silero_vad.onnx](../../android-app/app/src/main/assets/vad/silero_vad.onnx)（`643,854 B`）**不含** `16k/stft.forward_basis_buffer`（v6）也不含 `If_0_then_branch__Inline_0__stft.forward_basis_buffer`（v5），屬於 **Silero VAD v4**，**無法直接餵給 `tinyasr`**！必須使用 `models/silero_vad.onnx.gz`（`1,936,861 B` gz，MIT 授權，Silero VAD v5/v6）。
3. **78 語語種辨識器 `tinylid`（`models/tinylid.bin.gz`，`3.70 MiB` gz / `~31 MiB` RAM）**：
   - 架構為 4-bit 量化的 Whisper-tiny encoder（4 層, `d=384`）+ attention pooling + 線性分類頭；載入時反量化為 f32（佔 ~31 MiB RAM）。
   - 可掛載 Silero VAD（`tinylid_set_vad`）過濾音樂與背景噪音後才判別語種；支援 `tinylid_detect(..., candidates, ...)` 限縮在候選語言子集內判斷。
4. **跨語分段模型 `tinypar`（`models/tinypar.tpar.gz`，`698 KiB` gz）與熱詞偏置 `ContextGraph`（`src/context.rs`）**：
   - `tinypar`：僅 790 KB 的 4 層 INT4 Transformer，針對超過 300 字的長段聽寫在結束時自動插入 `\n` / `\n\n` 段落。
   - `ContextGraph`：純 Rust Aho-Corasick 淺層融合（與 Icefall / sherpa-onnx 同語意），在 beam=4 解碼時自動替最多 32 個罕見詞／人名／專有名詞加分（預設分數 `1.3`，部分匹配失敗 100% 退還分數避免誤觸）。

### 2.3 SIMD 加速、執行緒模型與安全稽核
- **SIMD 核心（`src/kernels.rs`）**：
  - ARM64：執行期透過 `is_aarch64_feature_detected!("i8mm")` / `is_aarch64_feature_detected!("dotprod")`（Linux/Android 讀 `getauxval` 輔助向量，Apple 讀 `sysctlbyname`）自動分派 `i8mm` → `dotprod` → 基礎 NEON。
  - x86_64：自動分派 `avx512vnni` → `avxvnni` → AVX2 → AVX。
  - **無任何 `dlopen`／`dlsym` 呼叫**，比我方現有 `libkeyboard_wander_jni.so` 與 `libsqlcipher.so` 更乾淨。
- **零網路與系統呼叫實查**：
  - 掃描 `tinyasr/src/**` 全部 14 支 `.rs` 檔：**0 個 `std::net`、`TcpStream`、`UdpSocket`、`http`/`https` 客戶端、`std::process::Command`**（`src/context.rs` 內的 2 個 `https://t.me/...` 僅為單元測試字串常數）。
  - 唯一外部系統 I/O 為 `std::fs::File`（讀取本機已解壓模型檔）。編入 `:offline_ai` 後可 100% 通過 Gate 4C2 原生符號審計。
- **大核親和性（`include/tinyasr.h:89-105`）**：
  - `tinyasr` 特別提醒 Android 大小核（big.LITTLE）裝置上**混合大小核執行多執行緒反而會因等最慢核心而變慢**。建議在專屬解碼執行緒讀 `/sys/devices/system/cpu/cpu*/cpu_capacity` 透過 `sched_setaffinity` 釘在效能大核上（通常 2–3 核），並以 `tinyasr_set_threads(m, bigCores)` 啟動。
- **⚠️ Zero-Retention（PCM 記憶體零殘留）稽核發現**：
  - `src/session.rs:67-68,80`（`Session::pending`, `aud`, `vbuf`）與 `src/file.rs:33`（`Transcription::audio`）皆以 `Vec<f32>` 暫存未加密音訊，**目前未實作 `Drop` 主動清零**。
  - 由於我方從原始碼靜態編譯 `tinyasr`，可在 vendor 層（`third_party/tinyasr`）加上約 15 行 `impl Drop` 以 `core::ptr::write_volatile` 歸零上述音訊緩衝，搭配既有的 `NativePcmWipe.scrub()` 即可達成比 `sherpa-onnx` 更嚴格的 100% PCM 閱后即焚。

### 2.4 與現行 Keyboard-Wander 語音堆疊資源對比

| 指標 | 現行中階 `X-ASR` (`sherpa-onnx`) | 現行旗艦 `Qwen3-ASR-0.6B` (`sherpa-onnx`) | 評估對象 `tinyasr` (單語言包) |
| :--- | :---: | :---: | :---: |
| **Native 執行期 `.so`（單 ABI, arm64-v8a 實測）** | **`29.21 MB`**<br>(`libonnxruntime.so` 22.25 MB + `libsherpa-onnx-jni.so` 6.96 MB) | 共用同上 `29.21 MB` | **預估 `~0.8–1.2 MB`**<br>（對照編譯後 WASM 僅 `0.88–0.94 MB`，減幅 ~96%） |
| **模型磁碟下載體積** | `167.55 MiB`（`175.69 MB`, 4 檔） | `941.29 MiB`（`987.02 MB`, 6 檔） | **`28.73–37.89 MiB`**（單檔 `.tzf.gz`；解壓後約 ~40–50 MiB） |
| **執行期常駐 RAM 估算** | `~350–450 MiB`（已關 ORT prepacking/KleidiAI） | `~1.3–1.8 GiB`（建議 12 GB RAM 以上旗艦機） | **`~100–120 MiB`**（若掛載 `tinylid` 另加 ~31 MiB） |
| **推論速度（實測參考）** | 快（ARM64 3 執行緒，需停頓切段） | 較慢（旗艦機適用，預覽門檻 2.5s 保護） | **極快（~48× 即時於 Galaxy Z Fold7）＋真串流即時出字** |
| **支援語言數** | 中英雙語混說（2 語） | 多語＋台語／粵語口音 | **75 語言（覆蓋我方 18 / 19 語＋粵語；缺 `fil` 與台語）** |
| **台灣中英混說** | ✅ **極強（專訓主力）** | ✅ **極強** | ⚠️ **弱點風險（單語架構，`zh` 僅 178 拉丁 BPE，須實測）** |
| **熱詞／個人詞庫偏置** | 現行未啟用（Transducer greedy） | 無 | ✅ **原生內建 `ContextGraph`（最多 32 詞，可接 SQLCipher 自造詞）** |
| **內建標點與大小寫** | ✅ 有 | ✅ 有 | ✅ 有（`zh-Hant` 原生輸出 `「」`、`。？！`） |
| **iOS 共用可行性** | 需另外維護 WhisperKit / sherpa-onnx iOS | 過重 | ✅ **同一份 Rust `libtinyasr.a` 支援 `aarch64-apple-ios` + GCD** |

---

## 三、商業授權與合規白皮書級稽核

依據 [AGENTS.md §4](../../AGENTS.md) 與 [docs/02](../02-Lexicon-Security-and-Compliance-Whitepaper.md)，含自願贊助（Play Billing Tip Jar）之 App 在法律上屬於**商業性使用（Commercial Use）**，必須同時審查**程式碼、相依套件、模型權重、內建輔助模型、訓練語料**五個層級：

| 層級 | 元件／來源 | 確切授權 | 商用判定 | 具體合規義務與防呆規則 |
| :--- | :--- | :--- | :---: | :--- |
| **1. Rust 推論程式碼** | `dkaraush/tinyasr` (`src/**`, `include/**`) | **Apache-2.0** | 🟢 合法商用 | 於 3 份 `THIRD-PARTY-NOTICES.txt`（由 `verify_repo_hygiene.py` 稽核）完整附註 Apache-2.0 條款與原著版權；若有本地修改（如加 `Drop` PCM 清零），須依 Apache-2.0 §4(b) 標示修改聲明。 |
| **2. 第三方 Rust Crates** | `Cargo.toml` `[dependencies]` | **無（0 相依）** | 🟢 零傳染風險 | 僅使用 Rust `core`/`alloc`/`std`（Apache-2.0 / MIT 雙授權），不存在隱藏 GPL/LGPL/MPL crate。 |
| **3. ASR 與分段權重** | `TelegramMessenger/TinyASR` (`models/*.tzf.gz`, `tinypar.tpar.gz`, `checkpoints/float32/*`) | **Apache-2.0** | 🟢 合法商用 | README 與 HF model card 明文將 `models/` 與 `checkpoints/` 全數以 Apache-2.0 釋出；商用閉源分發無須開源我方 App。 |
| **4. 輔助模型權重** | `silero_vad.onnx`（v5/v6）<br>`tinylid.bin`（Whisper-tiny encoder 基底） | **MIT**（Silero VAD）<br>**Apache-2.0** + **MIT**（Whisper） | 🟢 合法商用 | Silero VAD 與 OpenAI Whisper 原已列於 [AGENTS.md §4](../../AGENTS.md) 許可清單；若納入 `tinylid`，於致謝頁同時註明 `tinyasr (Apache-2.0)` 與 `OpenAI Whisper (MIT)`。 |
| **5. 訓練語料歸屬** | `YODAS v3` (`espnet/yodas3`)<br>`kotib.ai`（僅烏茲別克語 `uz`） | **CC BY 3.0**（商用允許，非 NC/ND/SA） | 🟢 合法商用（須署名） | `CC BY 3.0` 允許商業用途與衍生作品，僅要求適當署名；於 `THIRD-PARTY-NOTICES.txt` 轉載 `tinyasr` 的 YODAS v3 (CC BY 3.0) 歸屬聲明（若日後納入 `uz` 再補 `kotib.ai`）。 |
| **6. 訓練腳本（排除）** | HF 倉庫 `train/`（含 `icefall` / NeMo TDT CUDA kernel） | 混合開源（僅訓練期） | ⚪ **不引入** | **紅線**：我方 App 僅 vendor GitHub 推論倉庫 `src/` + `include/`，**嚴禁**將 HF `train/` 納入專案樹。 |

> **法務總結**：`tinyasr` 通過我方最高規格商用審查，**零 GPL、零 LGPL、零 NC、零 ND、零 SA 風險**。

---

## 四、多語系能力深度分析（對齊 Keyboard-Wander 19 語與 18 鍵盤版面）

### 4.1 Keyboard-Wander 全 19 語（＋粵語／台語）對照矩陣

下表逐一比對 `ExtLanguageCatalog.kt`（18 鍵盤版面）與 `AppLocaleResolver`（19 國介面）在 `tinyasr/models.json` 中的實際對應、檔案大小（取自 GitHub tree 精確位元組數）與官方基準（FLEURS / Common Voice 17，數值為 WER / CER，純音節／字元語系為 CER）：

| 我方語系／鍵盤 ID | `tinyasr` 語言碼 | 對應模型包 | 壓縮大小（精確） | 同包共享語系 | FLEURS (WER/CER) | CV17 (WER/CER) | 備註與現況比較 |
| :--- | :--- | :--- | :---: | :--- | :---: | :---: | :--- |
| **繁體中文 (`zh-TW`)** | `zh-Hant` | `zh.tzf.gz` | **35.52 MiB** (`37,248,428 B`) | `zh-Hans`, `zh-Hant` | **9.0** (CER) | — | 原生支援 `「」` 與繁中獨占字表；仍建議過 OpenCC `s2twp` 校正兩岸用詞；**中英混說須實測** |
| **簡體中文 (`zh-CN`)** | `zh-Hans` | `zh.tzf.gz` | *(與繁中共用)* | `zh-Hans`, `zh-Hant` | 10.0 (CER) | 13.1 (CER) | 大幅勝出 ML Kit (20.2 / 26.0) |
| **英文 (`en`)** | `en` | `en-ru-uk.tzf.gz` | **31.85 MiB** (`33,400,935 B`) | `en`, `ru`, `uk` | 7.8 / 3.4 | 13.5 / 6.6 | 含 `eou_head`；顯著勝出 ML Kit (11.6 / 22.3) |
| **日文 (`ja_romaji`/`ja_flick`)** | `ja` (`ja-Hira`/`ja-Kana`) | `ja.tzf.gz` | **36.97 MiB** (`38,764,152 B`) | `ja`, `ja-Hira`, `ja-Kana` | 7.7 (CER) | 15.1 (CER) | `Zapformer TZF7`；勝出 ML Kit (11.9 / 19.8)；甚至可選純假名輸出 |
| **韓文 (`ko_2set`/`ko_cheonjiin`)** | `ko` | `ko.tzf.gz` | **36.02 MiB** (`37,771,646 B`) | `ko` | 5.5 (CER) | **5.1** (CER) | 勝出 ML Kit (8.2 / 11.9) 與 Apple Speech CV17 (6.4) |
| **越南文 (`vi_telex`/`vi_vni`)** | `vi` | `vi.tzf.gz` | **35.09 MiB** (`36,794,068 B`) | `vi` | **6.8 / 4.0** | **6.2 / 2.9** | 顯著勝出 ML Kit (9.9 / 13.2) 與 Apple Dict |
| **泰文 (`th_kedmanee`)** | `th` | `th-lo.tzf.gz` | **35.10 MiB** (`36,804,870 B`) | `th`, `lo` | 8.7 (CER) | 4.7 (CER) | 與 ML Kit 持平且完全離線 |
| **寮文 (`lo_la`)** | `lo` | `th-lo.tzf.gz` | *(與泰文共用)* | `th`, `lo` | **15.0** (CER) | **5.6** (CER) | ML Kit／Apple 皆無支援，重大加分 |
| **印尼文 (`id_ms` → `id`)** | `id` | `id-ms.tzf.gz` | **29.86 MiB** (`31,307,736 B`) | `id`, `ms` | **5.9 / 1.9** | **6.3 / 2.3** | 顯著勝出 ML Kit (10.2 / 9.9) |
| **馬來文 (`id_ms` → `ms`)** | `ms` | `id-ms.tzf.gz` | *(與印尼文共用)* | `id`, `ms` | **8.5 / 2.5** | **4.9 / 1.4** | 與我方 `id_ms` 卡片 100% 完美對應 |
| **緬甸文 (`my_mm`)** | `my` | `my.tzf.gz` | **34.18 MiB** (`35,838,550 B`) | `my` | **6.8** (CER) | — | ML Kit／Apple 皆無支援，極亮眼 |
| **高棉文 (`km_kh`)** | `km` | `en-km.tzf.gz` | **28.73 MiB** (`30,127,841 B`) | `km` *(內部亦含 `en`)* | **8.6** (CER) | — | ML Kit／Apple 皆無支援，支援音節 `join` |
| **西班牙文 (`es_es`)** | `es` | `en-es-it-pt.tzf.gz` | **30.71 MiB** (`32,201,841 B`) | `es`, `it`, `pt` *(含 `en`)* | 5.7 / 2.0 | 8.9 / 3.3 | 含 `eou_head`；一包覆蓋我方西／義／葡三語 |
| **葡萄牙文 (`pt_br`)** | `pt` | `en-es-it-pt.tzf.gz` | *(與西／義共用)* | `es`, `it`, `pt` | 6.5 / 2.2 | 9.1 / 3.5 | 同上 |
| **義大利文 (`it_it`)** | `it` | `en-es-it-pt.tzf.gz` | *(與西／葡共用)* | `es`, `it`, `pt` | 4.9 / 1.3 | 7.5 / 2.3 | 同上 |
| **法文 (`fr_fr`)** | `fr` | `fr-de.tzf.gz` | **30.78 MiB** (`32,274,593 B`) | `fr`, `de` | 8.8 / 3.0 | 13.6 / 5.0 | 遠勝 ML Kit (19.2 / 24.4)；一包覆蓋法／德 |
| **德文 (`de_de`)** | `de` | `fr-de.tzf.gz` | *(與法文共用)* | `fr`, `de` | 7.7 / 2.1 | 9.4 / 2.9 | 遠勝 ML Kit (13.6 / 15.9) |
| **俄文 (`ru_ru`)** | `ru` | `en-ru-uk.tzf.gz` | *(與英文共用)* | `en`, `ru`, `uk` | **5.1 / 1.4** | **7.6 / 2.1** | 與英文共享同一包 |
| **菲律賓文 (`tl_ph` / `fil`)** | — | **❌ 未支援** | — | — | — | — | **75 語中不含 Tagalog / Filipino**，須自動降級回 Google 系統語音並於 UI 明確標註 |
| **粵語 (`yue`，加值)** | `yue` | `yue.tzf.gz` | **37.89 MiB** (`39,728,127 B`) | `yue` | 11.1 (CER) | **6.8** (CER) | `Zapformer TZF7`；CV17 擊敗 Apple Speech (9.5)，非常適合港澳自訂商店頁用戶！ |
| **台語 (`nan`，對照)** | — | **❌ 未支援** | — | — | — | — | 仍由 `Qwen3-ASR` 旗艦包承擔 |

> **小計**：共 **12 個 `.tzf.gz` 檔案**（含 `yue.tzf.gz`，全下載也不過 ~384 MiB；一般用戶按需只裝 1–2 個包僅 **~30–70 MiB**；另首次下載自動附共用 `silero_vad.onnx.gz` `1,936,861 B`）即可讓 Keyboard-Wander 的 **18 / 19 國語系（含全東南亞稀有文字緬／高／寮／泰／越／印馬）與粵語獲得 100% 離線語音輸入**！

### 4.2 關鍵技術實查：`zh.tzf.gz` 繁簡機制與中英混說極限
1. **繁簡分離原理（`src/model.rs:1730-1748` + `zh/config.json`）**：
   - `zh.tzf.gz` 的 `vocab = 14,368`（`shared = 32`、`lang_size = 7,168`、`n_langs = 2`），但實查 `tokens.json` 發現 block1（`7200..14368`）全是 `<unused>`，真正的 7,168 詞表全部放在 block0（`32..7200`）。
   - 執行 `zh-Hant` 時，引擎依據 `lang.0.own`（所有純簡體字清單）自動將含簡體獨占字的 token 從 joiner 輸出矩陣剔除，並套用 `lang.1` 專屬標點規則（`「」`、`。？！`）；執行 `zh-Hans` 則反之。
   - **產品細節**：`zh-Hant` 雖能原生輸出正體字，但因訓練語料涵蓋港澳與海外華人 YouTube，可能仍含非台灣慣用詞；建議維持 `:ime` 側現有的 `convertVoiceOutput()`（依 `prefs.openccRegionalIdioms` 決定是否做台灣用詞正規化）。
2. **中英混說風險**：
   - 實查 `zh/tokens.json` block0 含 `6,941` 個中文／漢字 token 與僅 **`178` 個拉丁子詞**（如 `▁t`、`he`、`ing`、`▁the`），缺乏完整英文 BPE 詞彙；再加上 `tinyasr` v10 嚴格規定單次 session 僅限 1 個語言碼（不可傳 `"zh-Hant,en"`）。
   - 因此對於短英文單字夾雜（如「我明天要開 meeting、看 PDF、改 PR」），**實機準確率極可能不如專為中英混說訓練的 `X-ASR`（168 MB）與 `Qwen3-ASR`（941 MB）**。
   - **解法**：Phase 1 保留 `X-ASR` 為繁中／中英預設主力，將 `tinyasr` 定位為「**輕量極速多語離線引擎**」，並用台灣實測音檔（純繁中、中英混說、長句專有名詞）定量評估後再決策是否替換。

### 4.3 `tinylid` 的定位：為何 Keyboard-Wander 預設**不應**啟用自動語種偵測
- `INTEGRATION.md §4` 明確指出：`tinylid` 前 1–2 秒準確率不足，需等到累積 1/2/5/10/20 秒語音並在切換時重頭重解碼整段音訊，且會額外佔用 `~31 MiB` RAM。
- 反觀 Keyboard-Wander 的輸入法架構**本身已經精準知道使用者當下所在的鍵盤語系**（`v1.5.87` 已完成 `ExtLanguageCatalog.resolveSpeechLocale()`，連 `id_ms` 都會自動區分 `id-ID` / `ms-MY`）。
- **結論**：
  - **預設路徑（0 延遲、0 誤判、省 31 MiB RAM）**：直接以當前鍵盤語系決定 `tinyasr` 的 `lang`（`zh-TW`→`zh-Hant`、`zh-CN`→`zh-Hans`、`QWERTY_EN`→`en`、`ja_*`→`ja`、`ko_*`→`ko`…）。
  - **選用進階功能（Phase 2+）**：未來若要提供「不切鍵盤直接說外語」模式，才讓用戶另下載 `tinylid.bin.gz`（3.7 MiB），並嚴格將 `candidates` 限縮在使用者已安裝的語音包清單內。

---

## 五、三種整合與併合策略比較

### 方案 A（⭐ 強烈推薦）：雙引擎並存分階段併合（零風險、立即補齊 18 國離線語音）
- **架構配置**：於 `:offline_ai` 同時保留 `sherpa-onnx`（服務既有 `X-ASR` 168 MB 與 `Qwen3-ASR` 941 MB）並新增 `TinyAsrEngine`（`VOICE_TINYASR = 5`）；`:offline_ai` 維持**單一常駐模型槽**（載入 `tinyasr` 前必先釋放 `sherpa-onnx`，反之亦然，絕不同時佔用雙份 RAM）。
- **用戶端分工（清晰不混亂）**：
  1. **中英主力（既有台灣用戶零衝擊）**：預設維持 `X-ASR`（~168 MB，中英混說零幻覺）與 `Qwen3-ASR`（~941 MB，台語／粵語旗艦）。
  2. **15 國亞歐鍵盤離線語音（最大立即價值）**：Phase 1 採明確主動切換（`VOICE_TINYASR = 5`，不靜默覆寫既有 `X-ASR` 用戶行為）；切換至 `TinyASR` 後，於日／韓／越／泰／寮／印馬／緬／高棉／西／葡／義／法／德／俄或純英文鍵盤按麥克風即 **100% 離線辨識**對應已下載語言包；未下載對應包或遇到不支援語言（`fil-PH`）則於語音條直接提示並引導下載／一鍵切回 Google 系統語音。
  3. **輕量省空間中文／粵語選項**：於「離線語音模型」頁提供 `TinyASR 中文輕量版`（35.5 MiB）與 `TinyASR 粵語版`（37.9 MiB），讓低階 4–6 GB RAM 手機與港澳用戶大幅受益。
- **優缺點**：
  - ✅ 既有 `X-ASR` / `Qwen3-ASR` 零回歸、可做真實台灣語音 A/B 實測、隨時可獨立開關或回滾。
  - ⚠️ 過渡期 APK 體積增加約 `~1 MB / ABI`（尚未移除 `sherpa-onnx` 的 29.2 MB/ABI）。

### 方案 B（中長期瘦身目標）：以 `tinyasr` 全面取代 `X-ASR` 與 `sherpa-onnx`
- **前提條件**：僅在完成實機 A/B 評測確認以下兩點後才執行：(1) `zh.tzf.gz`（或自微調版）對台灣中英混說準確率能匹敵 `X-ASR`；(2) 接受移除 `Qwen3-ASR`（台語支援需另有替代方案）或僅在獨立 flavor 保留。
- **最大收益**：
  - 徹底移除 `libonnxruntime.so`（22.25 MB）與 `libsherpa-onnx-jni.so`（6.96 MB）→ **每 ABI 激減 ~28 MB、AAB 下載體積減少 ~10–14 MB**！
  - Android (`:offline_ai`) 與未來 iOS (`Main Container App`) 共用同一份零相依 Rust `libtinyasr.a`，跨平台維護成本砍半。

### 方案 C（進階差異化路線）：微調 `checkpoints/float32/zh` 打造台灣專屬 `zh-tw-en` 輕量模型
- 因 `TelegramMessenger/TinyASR` 已將 `checkpoints/float32/zh`（Apache-2.0）與完整 `train/` 訓練＋INT4 QAT 匯出腳本（`qat_and_export.sh` / `export_tzf2.py`）全數開源，若實測發現原廠 `zh.tzf.gz` 在台灣腔與中英混說上有落差，未來可使用合法商用語料（如 Common Voice zh-TW + 合法開源中英混說語料）進行輕量微調與 INT4 QAT，產出自有 **~36 MiB 台灣繁中＋中英混說專屬模型**，直接解鎖方案 B 的全部瘦身紅利。

---

## 六、端到端工程整合藍圖（對齊 `AGENTS.md` 與 `docs/05` 紅線）

### 6.1 三行程物理隔離與模組歸屬（Gate 4 零破壞）

```mermaid
flowchart LR
    subgraph IME[":ime 獨立行程 (物理斷網 / BFU)"]
        VSC["VoiceSessionController\n傳遞 speechLocale (IPC v5)"]
        VBAR["VoiceBarView\n即時顯示 partial / final"]
    end

    subgraph APP[":app-settings 主行程 (HTTPS 下載 / 雙雜湊驗證)"]
        DL["TinyAsrPackDownloader\nHF 固定 Commit SHA 直載 (零 R2)\nSHA-512 + BLAKE3-512 + 防解壓炸彈"]
        CAT["TinyAsrCatalog\n釘死 commit 688bb321… 與雙雜湊"]
    end

    subgraph AI[":offline_ai 獨立行程 (exported=false, 非 BFU)"]
        OVS["OfflineVoiceService"]
        VMS["TinyAsrModelStore (與 sherpa-onnx 單槽互斥)"]
        JNI["libkeyboard_wander_tinyasr.so\n(C++ JNI + 靜態連結 Rust libtinyasr.a)"]
    end

    VSC -- "AIDL IVoiceService (speechLocale)" --> OVS
    OVS -- "IVoiceCallback (PARTIAL / FINAL_REPLACE)" --> VSC
    OVS --> VMS --> JNI
    CAT --> DL
    DL -- "原子寫入 CE filesDir/models/tinyasr/*.tzf" --> VMS
```

- **物理隔離鐵律**：
  - `libtinyasr.a` 與薄 JNI 橋接 `libkeyboard_wander_tinyasr.so` **100% 僅編入 `:offline_ai`**（`android-app/offline_ai/src/main/cpp/`），**嚴禁**被 `:ime`、`:core-ffi`、`:ipc-contract` 參照。
  - **Gate 4A / 4B / 4C1**：`:ime` classpath 白名單（12 個元件）與 560 支 bytecode 掃描完全不受影響。
  - **Gate 4C2 / 4C3**：於 [app/build.gradle.kts](../../android-app/app/build.gradle.kts) 將 `libkeyboard_wander_tinyasr.so` 加入 `netCleanTargets`（強制 0 POSIX 網路符號與明禁 `dlopen`；`allowedDynamicLoad` 僅核准經 `llvm-objdump` 實證源自 Rust `panic_abort::android::android_set_abort_message` 之單一 `dlsym@LIBC`，且自動受 Gate 4C3 檢查所有 LOAD segment `>= 0x4000` 16 KB 對齊）。

### 6.2 Rust 跨編譯工具鏈與 16 KB ELF 對齊（已確認本機環境）
- **本機實查**：已安裝 `rustc 1.96.0` / `cargo 1.96.0` / `rustup`（`tinyasr` `edition = "2024"` 最低要求 `1.85+`，本機版本完全滿足）。目前僅裝有 Windows host target，整合時補裝兩支 Android target 即可：
  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```
- **程式碼管理方式**：遵循現有 `third_party/` 規範（比照 `BLAKE3`、`liboqs`、`libsodium`），將 `dkaraush/tinyasr` 鎖定特定 Commit SHA 納入 `third_party/tinyasr/`（`setup_third_party.sh` 同步管理，並套用最小 Zero-Retention `Drop` patch）。
- **NDK 30 連結與 16 KB 頁面強制對齊**：
  - 編譯 `libtinyasr.a` 時傳入 `--release --features c-api`，並確保所有 `.so` 連結階段皆帶 `-Wl,-z,max-page-size=16384 -Wl,--gc-sections`（在 `:offline_ai/src/main/cpp/CMakeLists.txt` 連結 `libtinyasr.a` 產出 `libkeyboard_wander_tinyasr.so` 時強制指定），並將 `panic = "abort"` + `strip` 保留 Release `SYMBOL_TABLE`。

### 6.3 Silero VAD v5/v6 共存與 0-byte APK 膨脹設計
- 實查顯示現有 APK 內建 [silero_vad.onnx](../../android-app/app/src/main/assets/vad/silero_vad.onnx)（643 KB）為 v4，而 `tinyasr` 要求 v5/v6（`1.85 MiB` gz）。
- **推薦做法（APK 零膨脹、舊引擎零風險）**：
  - 不改動 APK 內建給 `sherpa-onnx` 使用的 `assets/vad/silero_vad.onnx`（v4）。
  - 將 MIT `silero_vad_v6.onnx.gz` 視為 TinyASR 共用基礎依賴檔，於使用者**首次下載任一 TinyASR 語音包時**由 `VoiceModelDownloader` 一併下載、雙雜湊校驗並解壓至 CE `filesDir/models/tinyasr/silero_vad.onnx`（只下載一次，所有 TinyASR 語音包共享，不增加 APK 任何 1 byte）。

### 6.4 安全下載與解壓防炸彈流程（零 R2、HuggingFace Commit SHA 釘死直載）
- **絕對禁止**直接請求或解析上游無簽章的 `TelegramMessenger/TinyASR/resolve/main/models.json`，也**不使用** `/resolve/main/` 浮動連結。
- **與現行 `X-ASR` / `Qwen3-ASR` 完全一致的零 R2 供應鏈路徑（R2 佔 `0 bytes`）**：
  1. 本機於建置期離線對 12 個 `.tzf.gz` 與共用 `silero_vad.onnx.gz` 逐檔計算精確 `expectedGzBytes`、`SHA-512`（128 hex）與 `BLAKE3-512`（128 hex），釘死在 `:ipc-contract` 的 `TinyAsrCatalog`（純字串常數，零網路依賴）。
  2. 所有下載 URL 嚴格釘死於不可變的 HuggingFace Commit SHA `688bb321efd4609a4ff1378647faba0a6ce4e48e`（`https://huggingface.co/TelegramMessenger/TinyASR/resolve/688bb321efd4609a4ff1378647faba0a6ce4e48e/models/<filename>`），並於初始連線及每次 HTTP 30x 轉址（最多 5 次）共用 `VoiceModelDownloader.isAllowedVoiceDownloadUrl()` 白名單（僅放行 `huggingface.co`、`*.huggingface.co`、`hf.co`、`*.hf.co`）。
  3. **Gzip 安全解壓護欄（防 Zip Bomb）**：
     - 先對下載完成的 `.gz` 檔執行 **精確位元組長度 ＋ SHA-512 ＋ BLAKE3-512 雙雜湊校驗**（未過立即拋出 `SecurityException` 並刪除暫存）。
     - 通過後以 `GZIPInputStream` 串流解壓至 `.tmp`，強制上限（單一 `.tzf` 解壓不得超過 `128 MiB`、`silero_vad.onnx` 不得超過 `8 MiB`，`.tzf` 必驗 3-byte magic `TZF`），完成 `fd.sync()` 後原子 `renameTo` 成為 `filesDir/models/tinyasr/<pack>.tzf`（並清除 `.gz`）。
     - 註：此策略與現行 `X-ASR`／`Qwen3-ASR` 相同（R2 儲存成本 `0`；中國大陸無 VPN 用戶直連 `huggingface.co` 較受限）。

### 6.5 IPC、Prefs 與即時串流串接（近乎零破壞現有合約）
1. **Prefs（無須強升 schema）**：
   - `KeyboardWanderPrefs.kt` 新增 `const val VOICE_TINYASR = 5`（沿用既有 `voiceEngineMode` 欄位，既有 `schema 36` 無須遷移）。
   - 已安裝的 TinyASR 語言包直接由 `OfflineModelRegistry` 掃描 CE `filesDir/models/tinyasr/*.tzf` 並快取（比照既有 `isValidZipformerCtcDir` 邏輯，免在 Prefs 新增冗餘欄位）。
2. **AIDL（復用現有 `PROTOCOL_VERSION = 5`！）**：
   - `IVoiceService.startSession(..., String speechLocale, IVoiceCallback callback)` 在 `v1.5.87` **已具備 `speechLocale`**！
   - 在 `:offline_ai` 建立純函式 `TinyAsrLocaleMapper.resolve(speechLocale: String): Pair<String, String>?`（回傳 `packId` 與 `tinyasrLangCode`），例如：
     - `zh-TW` → `("zh", "zh-Hant")`｜`zh-CN` → `("zh", "zh-Hans")`｜`yue-*` → `("yue", "yue")`
     - `en-*` → `("en-ru-uk", "en")`｜`ru-*` → `("en-ru-uk", "ru")`
     - `ja-*` → `("ja", "ja")`｜`ko-*` → `("ko", "ko")`｜`vi-*` → `("vi", "vi")`
     - `th-*` → `("th-lo", "th")`｜`lo-*` → `("th-lo", "lo")`
     - `id-*` → `("id-ms", "id")`｜`ms-*` → `("id-ms", "ms")`
     - `my-*` → `("my", "my")`｜`km-*` → `("en-km", "km")`
     - `es-*` / `pt-*` / `it-*` → `("en-es-it-pt", "es"/"pt"/"it")`
     - `fr-*` / `de-*` → `("fr-de", "fr"/"de")`
     - `fil-*` / `tl-*` → `null`（自動提示或轉用 Google 系統語音）
3. **串流事件對應 `OfflineVoiceService`**：
   - `OfflineVoiceService` 在 `VOICE_TINYASR` 模式下直接將 `PcmAudioCapturer` 產出的 16 kHz `FloatArray` 餵給 `TinyAsrBridge.push(pcm)`（用完立刻 `NativePcmWipe.scrub(pcm)`）。
   - 解析回傳 JSON 事件陣列：
     - `partial`（合併 `open` + `tail`，依 `"join": true` 決定是否省略詞間空白）→ 發送 `IVoiceCallback.onTranscript(..., PHASE_PARTIAL, ...)`；
     - `commit` → 累計／發送 `IVoiceCallback.onTranscript(..., PHASE_FINAL_REPLACE, ...)`；
     - 使用者手動停止或靜默超時 → 呼叫 `tinyasr_session_finish()` 刷出最後 `commit`，隨後 `tinyasr_session_free()`（觸發 `Drop` 清零所有內部 PCM）。
   - **`:ime` 側幾乎零改動**：`VoiceSessionController`、`VoiceBarView`、靜默倒數、聲波膠囊皆直接相容；僅補上 `VOICE_TINYASR` 顯示名稱（19 語 i18n 鍵）及語音條精準缺包／不支援語系（如 `fil-PH`）提示。Phase 1 維持明確選用 `VOICE_TINYASR = 5`，不靜默搶占既有 `X-ASR` 預設流程。
4. **進階亮點 — 個人自造詞庫熱詞偏置（零隱私外洩版）**：
   - 在非密碼框、非金融裝甲、非無痕模式且 CE 已解鎖時，可由 `:ime` 透過選用參數（或 `:offline_ai` 唯讀讀取高權重前 24 個 `user_phrase`，待評估 BFU/跨行程鎖成本）呼叫 `tinyasr_session_set_context(s, phrases, NULL, NULL, 1.3f)`。
   - **安全鐵律**：裝甲／無痕／密碼框（`isLearningBlocked()`）嚴格傳 `NULL` 不偏置，確保絕不洩露個人詞庫。
5. **iOS 雙平台延伸價值**：
   - 依 [AGENTS.md §2.2](../../AGENTS.md)，iOS Keyboard Extension 記憶體硬上限為 **40 MB**，因此 `tinyasr`（~100–120 MiB）在 iOS 端同樣**只能置於 Main Container App** 執行（嚴禁塞進 `KeyboardExtension.appex`），並透過 `tinyasr_set_parallel_for` 直接對接 Apple GCD `dispatch_apply_f`。

---

## 七、風險清單與緩解對策

| 風險項目 | 等級 | 緩解對策 |
| :--- | :---: | :--- |
| **台灣中英混說準確率落差** | **高** | Phase 1 保留 `X-ASR` 為中文預設主力，先用 50–100 句台灣日常＋中英混說實測對照 WER/CER，不盲目替換。 |
| **菲律賓文（`fil`）與台語（`nan`）缺口** | **中** | UI 明確標示 `fil` 使用 Google 系統語音、台語使用 `Qwen3-ASR`；語言對應表為 `null` 時優雅提示並可一鍵切換。 |
| **上游 `models.json` 無簽章／無雜湊或 `main` 漂移** | **高** | 嚴禁直連上游 `models.json` 與 `/resolve/main/`；改採不可變 HF Commit SHA `688bb321efd4609a4ff1378647faba0a6ce4e48e` 直載（零 R2），所有檔案於本機 `TinyAsrCatalog` 釘死 `expectedGzBytes` + `SHA-512` + `BLAKE3-512`。 |
| **Rust 跨編譯加入建置管線複雜度** | **中** | 將 `libtinyasr.a` 建置封裝為獨立腳本（支援 Windows + WSL/Linux NDK 30，自動帶 `-Wl,-z,max-page-size=16384`），並由 Gate 4C2/4C3 自動把關。 |
| **Session 內部 PCM 未覆零** | **中** | 在 `third_party/tinyasr` 加上 `Drop` 覆零補丁（`write_volatile`），並在單元測試驗證釋放後緩衝歸零。 |
| **高頻切換語言包導致多次載入耗時** | **低** | `VoiceModelStore` 單一常駐模型槽記住 `(engineMode, packId)`，同語言包不重載；切換語言包時先 `tinyasr_free()` 並 `NativePcmWipe.purgeAllocator()` 再載入新包，保持 RAM 恆定 `<= 120 MiB`。 |

---

## 八、建議執行路線圖（M0 → M3）

1. **M0 — 1–2 天實測 PoC（不改 App 正式碼）**：
   - 本機裝 `aarch64-linux-android` target 並試編 `libtinyasr.a`（驗證 16 KB ELF 與 0 網路符號）。
   - 下載 `zh.tzf.gz`、`ja.tzf.gz`、`ko.tzf.gz`、`vi.tzf.gz`、`en-ru-uk.tzf.gz`、`silero_vad.onnx.gz`，以台灣繁中純中文、台灣中英混說、日／韓／越實錄音檔對照 `X-ASR` 與 `Qwen3-ASR`，量化 WER/CER 與即時延遲（RTF）。
2. **M1 — `:offline_ai` 引擎接入（3–5 天）**：
   - 納入 `third_party/tinyasr`（加 `Drop` PCM 清零補丁）與 `offline_ai/src/main/cpp/tinyasr_jni.cpp`，接上 `VoiceModelStore` 單槽互斥生命週期與 `OfflineVoiceService` `VOICE_TINYASR = 5` 串流迴圈；全過 Gate 4A/4B/4C1/4C2/4C3。
3. **M2 — 零 R2 下載器與 18 國離線語音上線（3–4 天）**：
   - 於 `TinyAsrCatalog` 釘死 12 個 `.tzf.gz` 與共用 `silero_vad.onnx.gz` 的不可變 HF Commit SHA URL、`expectedGzBytes`、`SHA-512` 與 `BLAKE3-512`（零 R2 儲存）；新增 `TinyAsrPackDownloader` 支援 Gzip 防炸彈解壓與共用 `silero_vad_v6`；更新 `OfflineAiModelsSection` UI（補 19 語 i18n）與 3 份 `THIRD-PARTY-NOTICES.txt`。
4. **M3 — 進階深化（依 M0/M2 回饋決定）**：
   - 接入 `ContextGraph` 個人自造詞熱詞偏置（裝甲態嚴格關閉）。
   - 評估是否以自有語料微調 `checkpoints/float32/zh` 解決台灣中英混說，進而評估退役 `sherpa-onnx` 釋放 ~28 MB/ABI。

---

## 九、主要一手參考來源
- [`dkaraush/tinyasr` Repository](https://github.com/dkaraush/tinyasr)（`README.md`, `INTEGRATION.md`, `Cargo.toml`, `LICENSE`, `models.json`, `include/tinyasr.h`, `include/tinylid.h`, `src/lib.rs`, `src/model.rs`, `src/session.rs`, `src/file.rs`, `src/ffi.rs`, `src/vad.rs`, `src/kernels.rs`, `src/context.rs`, `src/tinypar.rs`, `src/lid/mod.rs`）
- [`TelegramMessenger/TinyASR` HuggingFace Model Card](https://huggingface.co/TelegramMessenger/TinyASR)（`README.md`, `checkpoints/README.md`, `train/README.md`, `checkpoints/float32/{zh,ja,yue,en-es-it-pt,en-km}/config.json`, `checkpoints/float32/zh/tokens.json`）
- Keyboard-Wander 專案一手原始碼：[AGENTS.md](../../AGENTS.md)、[docs/02](../02-Lexicon-Security-and-Compliance-Whitepaper.md)、[docs/05](../05-Android-Closed-Beta-Baseline-and-Guardrails.md)、[VoiceModelStore.kt](../../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/VoiceModelStore.kt)、[OfflineVoiceService.kt](../../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt)、[VoiceContract.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/VoiceContract.kt)、[android-app/offline_ai/build.gradle.kts](../../android-app/offline_ai/build.gradle.kts)
