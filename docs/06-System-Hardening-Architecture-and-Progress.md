# 系統面強化：完整進度、功能清單與架構總覽（`2f674a6 → 52b489c`）

> **建立日期**：2026-12-21  
> **基線版本**：`versionName = "1.4.21"` / `versionCode = 78`（未升版、未 push 至遠端）  
> **Git 範圍**：`2f674a6..52b489c`（`main` 分支，共 **8 個提交、61 個檔案變更、`+5,809 / -96` 行**）  
> **排除範圍**：不包含香港粵語／速成倉頡／自訂 `.cin` 生態，亦不包含純注音「雙碼注音」實驗鍵盤排列。  
> **授權政策**：主程式 APK 與預設官方可下載擴充包嚴格維持 **100% 寬鬆可商用授權**（`MIT` / `BSD` / `Apache-2.0` / `ISC` / `CC0` / `CC BY 3.0/4.0`），排除 `GPL` / `LGPL` / `AGPL` / `CC BY-SA` / `CC BY-ND` / `NC`。

---

## 1. 完成狀態總結

- **可獨立完成的系統強化項目：100% 完成並通過本地驗證與提交。**
- **尚未執行項目（皆需外部語料、離線私鑰、實機或 macOS/iOS 環境）：**
  1. 彙整大規模 100% 寬鬆授權台灣語料 TSV 餵入 `lexicon-pipeline/build_ngram_fkdict.py --tsv`（提升 `corpus_tw_v2` 的 `formal` Top-1，目前 `55.00%`）。
  2. 於離線機器執行 `fk_signer keygen` 產生正式 `Ed25519` + `ML-DSA-65` 根金鑰，僅將公鑰釘選進 [ManifestUpdater.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ManifestUpdater.kt)（目前刻意保持空白 Fail-Closed）。
  3. 取得寬鬆授權 `int8` 語意重排模型權重後，接入 [OfflineRerankService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineRerankService.kt) 既有 `libonnxruntime.so` 推論 hook。
  4. 升版號、push 與實機煙霧測試（`scripts/verify_device_gates.ps1`、零 TX/RX 確認、YouTube + 麥克風切換、擴充包 SAF 匯入／回滾／熱重載、長按忘詞與風格切換），以及 Stage 2 iOS `.xcframework` / `<= 40 MB` Jetsam 驗證。

*(另：工作區內既有未追蹤檔案 `design-demos/keyboard-wander-22-themes-preview.html` 與 `design-demos/website-10-themes-preview.html` 刻意維持未動。)*

---

## 2. 跨層版本與契約總表（同步現行 `v1.5.62 / 141` 契約）

| 層級 | 權威檔案 | 當前版本／常數 | 關鍵不變量 |
| :--- | :--- | :---: | :--- |
| **App 基線** | `android-app/app/build.gradle.kts` | `1.5.62 (141)` | §1 紀錄原 `2f674a6 → 52b489c` 歷史段落，本表追蹤現行發版契約 |
| **C Engine ABI** | [keyboard_wander_core.h](../core-engine/include/keyboard_wander_core.h) | **`FK_ABI_VERSION = 7`** | 結構體大小與版本雙重校驗；對齊 `NativeCoreEngine.EXPECTED_ABI_VERSION = 7` 與 `OverlayPackStore.SUPPORTED_MAX_ABI_VERSION = 7`（`v1.5.3` 新增 `fk_engine_set_user_phrases` / `fk_engine_clear_user_phrases`） |
| **二進位詞庫格式** | [fkdict_reader.hpp](../core-engine/src/fkdict_reader.hpp) | **`format_version = 1`** | `FKDICT01` 固定 64B 標頭；`kind = 1` Shorthand / `2` SymSpellEn / `3` Pinyin / `4` TopicPack / `5` DictPatch / `6` NgramTable；含 `payload_sha256[8]` |
| **偏好設定 Schema** | [KeyboardWanderPrefs.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt) | **`CURRENT_SCHEMA_VERSION = 29`** | 原子寫入＋跨行程 `FileChannel` 鎖＋`v15→v28` 演進涵蓋按鍵間距、雙款離線語音整併、語音糾錯學習、26 主題、單手／浮動三模式獨立調整、36 點空間觸控校正、新手引導、`bottomOffsetDp = 0 dp` 預設與分排觸控補償／大千鄰鍵重力 |
| **個人加密資料庫** | [EncryptedUserDb.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/EncryptedUserDb.kt) / [user_db.hpp](../core-engine/src/user_db.hpp) | **`SCHEMA_VERSION = 3`** | SQLCipher AES-256（CE 區）、`MAX_BOOST_ROWS = 6,144`、`InMemoryUserDb.kMaxEntries = 8,192`、支援單筆檢視與精準忘記；`v3`（`v1.5.3`）新增 `user_phrase` 資料表（上限 `10,000` 筆 / `1,900,000` bytes UTF-8） |
| **加密換機備份** | [KeyboardWanderBackupCodec.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderBackupCodec.kt) | **`SCHEMA_VERSION = 1`** | Argon2id + XChaCha20-Poly1305；新增 `extraFieldsJson`（上限 64 鍵 / 64 KB，禁止覆寫已知欄位） |
| **離線重排 IPC** | [RerankContract.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/RerankContract.kt) | **`PROTOCOL_VERSION = 1`** | `HARD_TIMEOUT_MS = 100L`、`MAX_CANDIDATES = 8`、`MAX_PRECEDING_CHARS = 64`、嚴格雙射排列與單調 `nonce` 驗證 |
| **Zero-PII 報表** | [worker.js](../admin-console/src/worker.js) | **`keyboardwander-zero-pii-v1`** | 白名單僅接受 **17** 個純數值指標欄位（含 `active_packs`、`dictpatch_loaded`、`ngram_loaded`、`style_profile`、`ngram_hit_rate_permille`） |

---

## 3. 系統架構與三行程硬隔離

```mermaid
flowchart LR
  subgraph CORE["core-engine (純 C++20 / 零網路 / 0 KB 詞庫髒頁)"]
    ENG["KeyboardWanderEngine<br/>ABI v7"]
    FKD["FKDICT01 mmap(PROT_READ)<br/>靜態 + TopicPack(4) + DictPatch(5) + Ngram(6)"]
    NC["numeric_classifier.hpp<br/>數字量詞語境加權"]
    SP["SymSpellMmapEngine<br/>2D 鄰鍵精準備援 (FK_FLAG_HAS_COORDS)"]
    UDB["InMemoryUserDb (v2)<br/>8192 上限 + removeSelection()"]
    ENG --- FKD
    ENG --- NC
    ENG --- SP
    ENG --- UDB
  end

  subgraph IME[":ime 行程 (directBootAware=true / 零聯網)"]
    SVC["KeyboardWanderImeService"]
    REG["OverlayPackMountRegistry<br/>CE 唯讀掛載 + computeStamp() 熱重載"]
    BAR["CandidateBarView (長按忘詞)<br/>TopToolbarView (均/聊/書)"]
    PCACHE["PerAppInputStateCache<br/>RAM-only 風格記憶"]
    PUNCT["OfflinePunctuationSuggester<br/>非破壞性補標點 chip"]
    SVC --- REG
    SVC --- BAR
    SVC --- PCACHE
    SVC --- PUNCT
  end

  subgraph SET[":app-settings 行程 (唯一聯網 / FLAG_SECURE)"]
    STORE["OverlayPackStore<br/>FKDICT01 + payload_sha256[8] + .prev 回滾"]
    PUI["OverlayPacksSection<br/>SAF 匯入 / 授權與雜湊 / 一鍵回滾"]
    VAULT["EncryptedVaultSection<br/>已學詞彙檢視與單筆忘記"]
    DL["VoiceModelDownloader<br/>mirrorUrls + 可選 BLAKE3-512"]
    ZPD["ZeroPiiDebugSection + PerfMetricsFormatter<br/>17 項純數值指標"]
    PUI --- STORE
  end

  subgraph AI[":offline_ai 行程 (directBootAware=false / exported=false)"]
    RS["OfflineRerankService<br/>IRerankService AIDL 骨架"]
    AS["OfflineVoice / Handwriting / Translate"]
  end

  IPC[":ipc-contract<br/>Prefs v15 / EncryptedUserDb v2 / BackupCodec / RerankContract"]

  IME --> CORE
  SET --> IPC
  IME --> IPC
  AI --> IPC
  STORE -->|"寫入 CE filesDir/packs/ (含 .meta/.prev)"| REG
  IME -.->|"未來可選綁定 (100ms hard timeout)"| RS
```

### 核心安全不變量
1. **`:ime` 零聯網與零 bloat**：`verifyImeClasspathDebug/Release`（Gate 4B）與 bytecode 掃描（Gate 4C1，334 class 檔）及 ELF 符號稽核（Gate 4C2）確保零網路／廣告／帳單／WebView／Clearcut 參照。
2. **Direct Boot (`BFU`) 與裝甲態隔離**：未解鎖前絕不存取 `filesDir/packs/` 或 `SQLCipher` CE 區；密碼欄／金融裝甲／手動隱身時，嚴禁數字量詞前文推測、嚴禁 Bigram 跨界前文、嚴禁個人學習寫入／忘詞、嚴禁原始按鍵或補標點提示與重排。
3. **16 KB 頁對齊**：`arm64-v8a` 與 `x86_64` 兩個 ABI 各 7 個 `.so` 全數通過 `>= 16 KB (0x4000)` 頁對齊檢查（Gate 4C3）。
4. **Fail-Closed**：`ManifestUpdater.kt` 未釘選正式根公鑰前拒絕任何遠端清單／熱修；`OverlayPackStore` 拒絕任何魔術標記、格式、ABI、邊界或 `payload_sha256[8]` 不符的 `.fkdict`；`OfflineRerankService` 未安裝模型時直接回報 `onSkipped("model_not_installed")`（0 MB 佔用）。

---

## 4. 完整提交歷史與功能明細（8 個提交）

| Commit | 階段 | 核心交付內容 |
| :--- | :--- | :--- |
| **`6408f8d`** | **Phase 1** | 同步 `docs/05`、`THIRD_PARTY_LICENSES.md`、`MASTER-BLUEPRINT.md`；新增 `scripts/verify_repo_hygiene.py`（3/3 `THIRD-PARTY-NOTICES.txt` SHA-256、Maven 依賴與授權表漂移、Android ICU4C 正則守門）；新增 `IcuRegexCompatibilityTest.kt`；建立 340 句分層評測 `gen_corpus_tw_v2.py` + `corpus_tw_v2.jsonl`（50/50 dev/holdout）與 `bench_tw_corpus.cpp --v2-baseline`；擴充 `VoiceModelDownloader.kt` 支援 `mirrorUrls` 與可選 `blake3Hex512`（跨來源切換先刪殘檔、大型語音包驗證成功即清 `.old_`）。 |
| **`9f226ec`** | **Phase 2A** | `FK_ABI_VERSION = 3`；`fkdict_reader.hpp` 擴充 `kind = 4/5/6`；新增零拷貝 `overlay_dict.hpp`（`TopicPack` / `DictPatch`）、淨室 `numeric_classifier.hpp`（數字量詞語境加權，裝甲態關閉）、`lexicon-pipeline/build_overlay_fkdict.py`；C ABI / JNI / `NativeCoreEngine` 新增 `mountPack` / `unmountPack` / `applyDictPatch` / `clearDictPatch` / `setStyleProfile` / `getNBest`；修正 `bench_tw_corpus.cpp` `committed_accum` 累計 bug。 |
| **`ef8c78a`** | **Phase 2B** | `FK_ABI_VERSION = 4`；新增 `ngram_table.hpp`（`kind=6`、`chat_x100`/`formal_x100` 雙風格）與有界 Bigram Lattice DP（`K=4`, `states<=8`, `L<=64`）；新增純寬鬆 MIT 資料建置器 `build_ngram_fkdict.py` 與 `build_sandhi_rules.py`；`:ime` 新增 `OverlayPackMountRegistry.kt`（CE 唯讀、上限 8 個主題包）；擴充 `admin-console`（`worker.js`、`manifest.example.json`、`public/index.html`）。 |
| **`8eea06b`** | **Phase 3** | `FK_ABI_VERSION = 5`；`user_db.hpp` 升 `schemaVersion = 2`、`kMaxEntries = 8192` 並新增 `removeSelection()`（裝甲態禁改）；`EncryptedUserDb` 新增參數化 SQL `queryBoosts()` / `deleteBoost()`；`EncryptedVaultSection`（`FLAG_SECURE`）新增已學詞彙搜尋與單筆忘記 UI；`PerAppInputStateCache` 擴充 RAM-only `styleProfile`；`PerfMetricsFormatter` 與 `ZeroPiiDebugSection` 顯示擴充指標。 |
| **`0393b83`** | **Phase 3 UI + Phase 4 骨架** | `CandidateBarView` 新增 `onCandidateLongClick`；`TopToolbarView` 新增精簡 `均/聊/書` 風格切換鈕；`KeyboardWanderImeService` 接線 `cycleStyleProfile()` 與非同步 `handleCandidateForget()`（封鎖裝甲／密碼／BFU／滑行／筆畫／聯想模式）；新增 `IRerankService.aidl` / `IRerankCallback.aidl` / `RerankContract.kt`（+ 單測）與 `:offline_ai` `OfflineRerankService.kt`（隔離註冊於 Manifest 與 `consumer-rules.pro`）。 |
| **`7dbe4cc`** | **Phase 3B** | `:ipc-contract` `KeyboardWanderBackupCodec.kt`（+ 單測）以 `extraFieldsJson` 保留未知頂層 JSON 欄位（<= 64 鍵 / <= 64 KB）；`:app-settings` 新增 `OverlayPackStore.kt`（零依賴 RFC 8259 平面 JSON 編解碼、64B `FKDICT01` + 邊界 + `payload_sha256[8]` 校驗、`.prev` 可逆一鍵回滾）與 `OverlayPacksSection.kt`（SAF 本機匯入、授權與雜湊展示、回滾／移除）並接入 `AdvancedSettingsSection`；`:ime` `OverlayPackMountRegistry.computeStamp()` 搭配 `syncOverlayPacksOnDbThread()` 實現解鎖後熱重載／卸載。 |
| **`05877a4`** | **Phase 3C** | `FK_ABI_VERSION = 6`；`symspell_engine.hpp` 新增零配置 `lookupSpatialNeighbor()` 啟用 `FK_FLAG_HAS_COORDS` 2D 觸控座標鄰鍵精準備援（僅英文無精準命中時啟動，精準詞與注音不受干擾）；`ngram_table.hpp` 新增 `ngram_hit_rate_permille` 指標貫通 C ABI / JNI / `PerfMetricsFormatter` / `ZeroPiiDebugSection` / `admin-console/src/worker.js`；`:ime` 新增純 Kotlin 非破壞性離線補標點建議器 `OfflinePunctuationSuggester.kt`（+ 單測）。 |
| **`52b489c`** | **Phase 3D** | `KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION = 15`，新增兩項預設關閉開關 `zhuyinShowRawKeys` 與 `offlinePunctSuggestEnabled`；接線 `ErgonomicsAndGesturesSection`、`KeyboardWanderImeService`（僅對當前未完成音節附加 `[raw]` 非可點擊標籤；補標點僅於候選列前置 `補「。」／補「？」` chip，絕不改寫 `Enter`）；補齊 `v14→v15` 遷移單元測試並同步 `docs/05`。 |

---

## 5. 新增／重大修改模組結構索引

- **`core-engine/`（C++20 核心，跨 Android / 未來 iOS）**
  - [keyboard_wander_core.h](../core-engine/include/keyboard_wander_core.h)、[keyboard_wander_c_api.cpp](../core-engine/src/keyboard_wander_c_api.cpp)
  - [keyboard_wander_engine.hpp](../core-engine/src/keyboard_wander_engine.hpp)、[keyboard_wander_engine.cpp](../core-engine/src/keyboard_wander_engine.cpp)
  - [fkdict_reader.hpp](../core-engine/src/fkdict_reader.hpp)、[overlay_dict.hpp](../core-engine/src/overlay_dict.hpp)、[ngram_table.hpp](../core-engine/src/ngram_table.hpp)、[numeric_classifier.hpp](../core-engine/src/numeric_classifier.hpp)、[symspell_engine.hpp](../core-engine/src/symspell_engine.hpp)、[user_db.hpp](../core-engine/src/user_db.hpp)
  - 測試與基準：[test_keyboard_wander_core.cpp](../core-engine/tests/test_keyboard_wander_core.cpp)、[bench_tw_corpus.cpp](../core-engine/tests/bench_tw_corpus.cpp)、[gen_corpus_tw_v2.py](../core-engine/tests/gen_corpus_tw_v2.py)、[corpus_tw_v2.jsonl](../core-engine/tests/corpus_tw_v2.jsonl)、[run_pc_gates.sh](../core-engine/tests/run_pc_gates.sh)
- **`android-app/ipc-contract/`**
  - [KeyboardWanderPrefs.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt)、[EncryptedUserDb.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/EncryptedUserDb.kt)、[KeyboardWanderBackupCodec.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderBackupCodec.kt)
  - [IRerankService.aidl](../android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/IRerankService.aidl)、[IRerankCallback.aidl](../android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/IRerankCallback.aidl)、[RerankContract.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/RerankContract.kt)
  - 測試：[IcuRegexCompatibilityTest.kt](../android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/IcuRegexCompatibilityTest.kt)、[KeyboardWanderBackupCodecTest.kt](../android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/KeyboardWanderBackupCodecTest.kt)、[RerankContractTest.kt](../android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/RerankContractTest.kt)、[KeyboardWanderIpcUnitTest.kt](../android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/KeyboardWanderIpcUnitTest.kt)
- **`android-app/core-ffi/`**
  - [keyboard_wander_jni.cpp](../android-app/core-ffi/src/main/cpp/keyboard_wander_jni.cpp)、[NativeCoreEngine.kt](../android-app/core-ffi/src/main/java/com/keyboardwander/coreffi/NativeCoreEngine.kt)
- **`android-app/ime/`**
  - [KeyboardWanderImeService.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt)、[CandidateBarView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/CandidateBarView.kt)、[TopToolbarView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/TopToolbarView.kt)
  - [OverlayPackMountRegistry.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/OverlayPackMountRegistry.kt)、[PerAppInputStateCache.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/PerAppInputStateCache.kt)、[OfflinePunctuationSuggester.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/OfflinePunctuationSuggester.kt)
  - 測試：[OverlayPackMountRegistryTest.kt](../android-app/ime/src/test/java/com/keyboardwander/ime/OverlayPackMountRegistryTest.kt)、[PerAppInputStateCacheTest.kt](../android-app/ime/src/test/java/com/keyboardwander/ime/PerAppInputStateCacheTest.kt)、[OfflinePunctuationSuggesterTest.kt](../android-app/ime/src/test/java/com/keyboardwander/ime/OfflinePunctuationSuggesterTest.kt)
- **`android-app/app-settings/`**
  - [OverlayPackStore.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/OverlayPackStore.kt)、[OverlayPacksSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/OverlayPacksSection.kt)、[AdvancedSettingsSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/AdvancedSettingsSection.kt)
  - [EncryptedVaultSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/EncryptedVaultSection.kt)、[ErgonomicsAndGesturesSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ErgonomicsAndGesturesSection.kt)、[VoiceModelDownloader.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/VoiceModelDownloader.kt)
  - [PerfMetricsFormatter.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/PerfMetricsFormatter.kt)、[ZeroPiiDebugSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ZeroPiiDebugSection.kt)
  - 測試：[OverlayPackStoreTest.kt](../android-app/app-settings/src/test/java/com/keyboardwander/settings/OverlayPackStoreTest.kt)、[PerfMetricsFormatterTest.kt](../android-app/app-settings/src/test/java/com/keyboardwander/settings/PerfMetricsFormatterTest.kt)、[VoiceModelDownloaderTest.kt](../android-app/app-settings/src/test/java/com/keyboardwander/settings/VoiceModelDownloaderTest.kt)
- **`android-app/offline_ai/`**
  - [OfflineRerankService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineRerankService.kt)、[AndroidManifest.xml](../android-app/offline_ai/src/main/AndroidManifest.xml)、[consumer-rules.pro](../android-app/offline_ai/consumer-rules.pro)
- **管線、維運與守門**
  - [build_overlay_fkdict.py](../lexicon-pipeline/build_overlay_fkdict.py)、[build_ngram_fkdict.py](../lexicon-pipeline/build_ngram_fkdict.py)、[build_sandhi_rules.py](../lexicon-pipeline/build_sandhi_rules.py)
  - [worker.js](../admin-console/src/worker.js)、[manifest.example.json](../admin-console/manifest.example.json)、[index.html](../admin-console/public/index.html)
  - [verify_repo_hygiene.py](../scripts/verify_repo_hygiene.py)

---

## 6. 最新驗證數據與執行範圍

| 驗證項目 | 對應 Commit | 結果 | 關鍵數據 |
| :--- | :---: | :---: | :--- |
| `scripts/verify_repo_hygiene.py` | `52b489c` | **PASS** | 3/3 `THIRD-PARTY-NOTICES.txt` 同步、7 項受追蹤依賴與授權表清潔、13 組主程式正則 Android-ICU4C 相容 |
| `node --check admin-console/src/worker.js` | `05877a4` | **PASS** | 無語法錯誤（`52b489c` 未動 JS） |
| C++ `run_pc_gates.sh` + `corpus_tw_200.jsonl` | `05877a4` | **PASS** | `0 failures`、0 網路符號；`Full Char 96.79%`、`Sent Top1 79.00%`、`Shorthand Top-3 90.00%`、`Mixed EN Top-3 98.00%`、`p99 189 µs`、`Dict mmap Dirty 0 KB`、`Total Private_Dirty 580 KB`（`52b489c` 未動 C++） |
| C++ `corpus_tw_v2.jsonl`（340 句分層） | `05877a4` | **PASS** | `Full Char 94.15%`、`Sent Top1 72.86%`（`chat 75.83%` / `formal 55.00%`）、`Hard Homophone Top1 87.50%`、`Track R Swap Top-3 80.00%`、`Numeric Class. Top1 30/30 (100%)`、`p99 180 µs`、`Dict mmap Dirty 0 KB`、`Total Private_Dirty 624 KB`、`Cold start 5.71 ms` |
| Android Debug 單元測試 | `52b489c` | **PASS** | `:ipc-contract:testDebugUnitTest`、`:app-settings:testDebugUnitTest`、`:ime:testDebugUnitTest` 全數通過 |
| Android Minified Release AAB + Gate 4 | `52b489c` | **PASS** | `:app:verifyStage0Isolation`、`:app:bundleRelease`、`:app:verifyReleaseIsolation` → `BUILD SUCCESSFUL in 1m 11s`；Gate 4A / 4B / 4C1（`334` class 零禁用引用）/ 4C2（`arm64-v8a` & `x86_64` 零網路符號）/ 4C3（各 7 ELF 皆 `>= 16 KB` 頁對齊）全數通過 |

---

## 7. Code Review 重點審查清單

請審查者直接對照 `git diff 2f674a6..HEAD`（並注意本文件本身）逐項檢核：
1. **安全性與零個資**：
   - `OverlayPackStore.kt`：header 解析溢位、路徑穿越、symlink/rename 失敗競態、`.prev` 交換一致性、RFC 8259 自寫 JSON 解析器邊界條件（逸出／負數／畸形輸入／`Number` 類型）。
   - `KeyboardWanderBackupCodec.kt`：`extraFieldsJson` 注入、巢狀深度／大小上限、與已知欄位隔離。
   - `KeyboardWanderImeService.kt`：密碼欄／金融裝甲／手動隱身／BFU 下，`handleCandidateForget`、`syncOverlayPacksOnDbThread`、`rawComposingKeys`、`pendingPunctSuggestion`、`cycleStyleProfile` 是否有任何漏網路徑。
   - `EncryptedUserDb.kt`：`queryBoosts` / `deleteBoost` SQL 參數化、`LIKE` 萬用字元逸出、執行緒安全與 `dbStamp` 競態。
   - `VoiceModelDownloader.kt`：`mirrorUrls` 切換時是否絕不跨來源續傳或降級 HTTP。
2. **C++20 記憶體與並發正確性**：
   - `overlay_dict.hpp` / `ngram_table.hpp`：檔案邊界、`pragma pack(1)` 未對齊存取風險（UBSan/ARM 嚴格對齊）、`NgramTable` 的 `mutable queries_/hits_` 與外部鎖契約、排序驗證。
   - `symspell_engine.hpp`：`lookupSpatialNeighbor` 浮點 `NaN`/`Inf` 座標輸入處理、陣列邊界、`kMaxWordLen` 與 `key_history_` 同步。
   - `keyboard_wander_engine.cpp`：`runBigramLatticeWalk` 複雜度與邊界、`clearDictPatch`/`clearNgramTable` 與 `unmountPack` 後指標懸垂風險、`raw_ascii_` vs `key_history_` 長度一致性（例如 Shift/退格/分段改詞/Track R 後）。
   - `user_db.hpp`：`removeSelection()` 同時清理 `counts_`、`ctx_index_`、`pending_queue_` 與 `evictIfNeeded()` 互動。
3. **UI 狀態機與互動回歸風險**：
   - `KeyboardWanderImeService.kt`：`rawComposingKeys` 在連打、空白鍵一聲、退格、候選選字、分段改詞、滑行後是否會不同步或顯示殘留。
   - `pendingPunctSuggestion` 在點擊候選詞、長按忘詞、翻譯模式、空白鍵、退格、`onStartInputView` 切換輸入框時是否正確清除／不會誤插入 `"補「。」"` 字面文字。
   - `OverlayPacksSection.kt`：SAF `tmpFile` 洩漏、取消/旋轉螢幕生命週期、`SettingsFeedbackGuard` 對話框衝突。
4. **合規與建置隔離**：
   - `:ime` 零聯網、`:offline_ai` `OfflineRerankService` 未導出且 `directBootAware="false"`、`consumer-rules.pro` 保留規則、R8/ProGuard 風險。
   - `OfflinePunctuationSuggester.kt` 與新增 Kotlin 檔是否皆無 Android ICU4C 風險正則與非寬鬆授權資產。
5. **測試覆蓋缺口與文件一致性**：
   - 對照 `docs/05`、`docs/06`、`docs/designs/system_hardening_and_decoding_upgrade.md` 與實碼是否仍有數字或行為落差。

---

## 8. Code Review 修復紀錄（`ecf33c5` 後續修復提交）

獨立唯讀審查結果：**`PASS WITH FINDINGS`**（0 `Critical`、3 `High`、12 `Medium`）。已於本輪一次修復並通過雙端全矩陣驗證：
- **High 全數修復**：
  - **H1**：[fkdict_reader.hpp](../core-engine/src/fkdict_reader.hpp)、[overlay_dict.hpp](../core-engine/src/overlay_dict.hpp)、[ngram_table.hpp](../core-engine/src/ngram_table.hpp) 改用 `readUnalignedPod<T>`（`std::memcpy`），消除 `#pragma pack(1)` 奇數筆 20B 未對齊存取 UB；`NgramTable` 補 `table0_offset % 8 == 0` 檢查與 rule-of-five move 建構／賦值；統一 `min_abi_version >= 1`（L4）。
  - **H2**：[KeyboardWanderImeService.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 拆分 `lastLoadedBoostsDbStamp`、於 `clearUserBoosts()` 前先 flush `pendingBoosts` 與 `popAllLearnedEvents()`，並將 `loadTopBoosts` 上限對齊 `EncryptedUserDb.MAX_BOOST_ROWS = 6,144`。
  - **H3**：`updateBopomofoReading()` 與 `refreshNextWordPredictions()` 守門改用 `isLearningBlocked() || isPasswordField || isDeviceLockedSafe()`，完整涵蓋 `manualIncognito`。
- **Medium／關鍵 Low 修復**：
  - **M4**：`mounted_packs_` 改由低至高優先套用、`dictpatch_` 最後執行覆蓋、`protect_top1` 設分數保底且不被 `applyNumericClassifierBoost()` 覆寫；負向 `score_delta` 執行 `std::stable_sort` 實際降權。
  - **M5**：`runBigramLatticeWalk()` 補上 `&& segment_overrides_.empty()`，避免覆蓋手動分段改詞。
  - **M6**：`symspell_engine.hpp` `lookupSpatialNeighbor()` 座標驗證改為 `!(tx >= 0 && tx <= 1 && ty >= 0 && ty <= 1)` 防堵 `NaN`。
  - **M7 / L9**：`handleCandidateForget()` 補擋 Email / 手寫 / 快捷詞態並於 `dbExecutor` 重檢狀態、長按預測／補標點 chip 回傳 `true` 吞掉 click、改走 `EncryptedUserDb.queryBoostsExactPhrase()`；`queryBoosts()` 補 `ESCAPE '\\'` 跳脫 `\\`, `%`, `_`。
  - **M8 + 額外發現**：修復 `rawComposingKeys.append(key)` 原本誤印 `KeySpec.toString()` 的真實 bug（改用 `key.code.toChar()` 限 `0x21..0x7E`）；補齊翻譯模式清空、一聲自動斷詞保留新音節首鍵、`decodeZhuyinGlide()` 清空。
  - **M9 / L11**：`beforeClause` 未包含 `justCommitted` 時自動補尾；非組字 `BACKSPACE` 清除 `pendingPunctSuggestion`；`OfflinePunctuationSuggester` 補 `~～…—]`。
  - **M10 / M11 / L7 / L14**：`OverlayPackStore` 加 `storeLock`、補 `table1/table2 == 0` 與排序／`action`／`strpool` 校驗、`installPackFromFile` 與 `rollbackPack` 失敗自動還原舊版與 `.prev`、補 `\b`/`\f` 跳脫、更正註解 `<= 6`；`OverlayPacksSection` 啟動清殘留 `import_*.fkdict`、改 `setOnDismissListener`、加回滾防連點鎖。
  - **M12**：`EncryptedUserDb.dbLastModified()` 改用 `BasicFileAttributes` 奈秒 mtime + size + `fileKey` 防同秒碰撞。
  - **M13**：`NgramTable` 的 `queries_` / `hits_` 改為 `mutable std::atomic<uint64_t>`（`memory_order_relaxed`）。
  - **M15**：`scripts/verify_repo_hygiene.py` 略過 `//` 單行註解並補掃 `.toRegex()`、`Regex(pattern = ...)` 與 `Pattern.UNICODE_CHARACTER_CLASS`。
  - **L6**：`syncOverlayPacksOnDbThread()` 檢查掛載回傳值，僅全部成功才推進 `lastLoadedPacksStamp`。
- **最新驗證**：
  - `run_pc_gates.sh`（`task-680`）：PASS（`0 failures`、0 網路符號、hygiene PASS、`corpus_tw_200` `96.79% / 79.00% / p99 161 µs / Dict Dirty 0 KB`、`corpus_tw_v2` `94.15% / 72.86% / Numeric 30/30 / p99 211 µs / Dict Dirty 0 KB`）。
  - Android 單元測試 + NDK + Minified Release AAB + Gate 4（`task-681` + `task-691`）：`:ipc-contract` / `:app-settings` / `:ime` 單測與 Debug/Release Gate 4A / 4B / 4C1（`334` class）/ 4C2 / 4C3 全數 PASS。
- **後續微調清潔提交（已完成）**：已一併修完 `M14`（`admin-console/public/index.html` 對齊 `published_at` / `android_min_recommended` / `disable_ane_on_ios_models` / `size_bytes`，省略空白雜湊）、`L1`（`full_tail_cands` 改用 Bigram DP 前綴）、`L2`（`preceding_tail_` UTF-8 字元起位元組對齊與移除 `matchAny`）、`L3`（`evictIfNeeded()` 同步清除 `pending_queue_`）、`L5`（`nativeRemoveUserBoost` 攔截 `\0`）、`L8`（`EncryptedVaultSection.refresh()` 補 `isFinishing || isDestroyed` 檢查）、`L13`（`build_ngram_fkdict.py` 重複邊警告）及 `docs/05` 舊章節數值同步。
  - 驗證（`task-730` + `task-731`）：Python/JS 語法、`verify_repo_hygiene.py`、`run_pc_gates.sh`（`0 failures`、`Dict mmap Dirty 0 KB`、`corpus_tw_200` `p99 169 µs`、`corpus_tw_v2` `p99 196 µs`）、`:app-settings:testDebugUnitTest`、NDK 雙 ABI 與 Debug/Release Gate 4A / 4B / 4C1（`334` class）/ 4C2 / 4C3 及 `:app:bundleRelease` 全數 PASS。
- **仍留待接線／外部條件**：`L10`（`extraFieldsJson` > 64 KB 策略，待多端互通啟用時處理）、`L12`（`OfflineRerankService.modelLoaded`，待取得寬鬆 `int8` 重排模型時補驗簽接線），`VoiceModelDownloader` 備份搬移 fallback，以及 §1 的 4 項外部資源任務。
