# 系統面全面強化與解碼升級完整規劃（Phase 1 → Phase 4）

> **文件定位**：針對 **鍵盤漫遊（Keyboard-Wander）** 在 `v1.4.21 / versionCode 78` 基線之上，吸收開源競品（`BopoMola`、`0c-ime`、`WenInk`）的優良工程與演算法概念後的系統面完整施工藍圖。  
> **明確排除範圍**：不包含香港粵語／速成倉頡／自訂 `.cin` 生態，亦不包含純注音概念的「雙碼注音」實驗鍵盤排列。  
> **授權政策決議**：**主程式 APK 與預設官方可下載 `.langpack` / `.dictpatch` 一律嚴格維持 100% 寬鬆可商用授權**（`MIT` / `BSD` / `Apache-2.0` / `ISC` / `CC0` / `CC BY 3.0/4.0`），**排除 `GPL`、`LGPL`、`AGPL`、`CC BY-SA`、`CC BY-ND` 與 `NC`**，避免衍生傳染義務或法務債。

---

## 1. 競品授權紅黑審計（2026-12-21 實測核對）

| 參考專案 | 程式碼授權 | 資料／模型授權查核結果 | 採用原則 |
| :--- | :---: | :--- | :--- |
| `Nanako0129/BopoMola` | `Apache-2.0` | `LICENSES/data.md` 顯示 `bigram.sjlm`、`classes.sjc`、`kn.sjkn`、`trigram*.sjt3`、`tinylm.sjtl`、`colloquial.sjlm`、`overlay-add.tsv` 及 `acg/it/legal/astro` 詞包多為 **`CC BY-SA 4.0`**；`萌典補詞` 另含 **`CC BY-ND 3.0 臺灣`**；僅 `quotes-add` / `acgmeme-add` 等少數清單為 `CC0`。 | 🟢 **僅借鏡架構與評測紀律，絕不打包其預建模型／疊加詞庫。** |
| `0c-biggo/0c-ime` | `AGPL-3.0-only` | 自有圖示 `CC BY-SA 4.0`。 | 🔴 **嚴禁抄碼、連結或混入詞庫；僅淨室自研純產品概念（如數字量詞語境、逾時退回統計）。** |
| `wenyenluan/WenInk` | `MIT` | 基於 `McBopomofo` + `OpenCC`。 | 🟢 其核心賣點（每 App 繁簡記憶）Keyboard-Wander 已於 `v1.4.13 (70)` 內建。 |

---

## 2. 不可妥協的系統不變量

1. **三行程硬隔離與 `:ime` 零聯網**：所有網路下載、清單驗簽、熱修管理僅存於 `:app-settings`；重型 AI 推論（語音／手寫／翻譯／未來語意重排）僅存於 `:offline_ai`；Gate 4A/4B/4C1/4C2/4C3/4D 必須全數通過。
2. **裝甲態與 Direct Boot (`BFU`) 絕對隔離**：密碼、OTP、金融 App 裝甲態、手動隱身或未解鎖前，嚴禁讀取游標前文、嚴禁觸發語意重排、嚴禁讀寫個人學習或背景麥克風。
3. **效能與 iOS 40 MB Jetsam 相容**：`core-engine` 維持純 C++20（零 Android 專用標頭），靜態詞庫／`.langpack`／`.dictpatch`／N-gram 表一律唯讀 `mmap(PROT_READ)`（`0 KB` 私有髒頁）；單鍵 `p99 <= 2000 µs`（目標 `< 300 µs`）；冷啟動 `<= 70 ms`。
4. **磁碟空間紀律**：輕量包（`.langpack` / `.dictpatch` / `manifest.json`）保留上一版供 1 秒回滾；大型離線語音包（`350–740 MB`）驗收切換成功後立即清除 `.old_` 備份，避免耗盡使用者儲存空間。

---

## 3. 分期施工架構（Phase 1 → Phase 4）

### Phase 1：地基閉環、CI 守門與分層評測（**本階段直接落地**）
1. **文件、基線與授權同步**：
   - 更新 [THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md) 對齊真實 Gradle 版本（`sqlcipher-android:4.22.0`、`sqlite:2.7.1`、`sherpa-onnx:2.0.4`、`billing:9.2.1`、`work-runtime:2.12.0`、`mlkit:*`）與全部 4 套離線語音包。
   - 更新 [docs/05-Android-Closed-Beta-Baseline-and-Guardrails.md](../05-Android-Closed-Beta-Baseline-and-Guardrails.md) 至 `v1.4.21 (78)`（`CURRENT_SCHEMA_VERSION = 14`）。
   - 於 [MASTER-BLUEPRINT.md](../../MASTER-BLUEPRINT.md) 標註現行實作真相（自研零拷貝 `PinyinEngine` 取代 `librime`、AdMob 尚未接入）。
2. **自動化 Repo Hygiene / CI 守門（`scripts/verify_repo_hygiene.py`）**：
   - 驗證三處 `THIRD-PARTY-NOTICES.txt` SHA-256 完全一致。
   - 驗證 `THIRD_PARTY_LICENSES.md` 與各模組 `build.gradle.kts` 依賴版號無漂移。
   - 掃描全專案 `android-app/**/src/**/*.kt` 的 `Regex(...)` / `Pattern.compile(...)`，禁止出現 Android ART ICU4C 不支援之 `(?U)` / `(?...U` 旗標及反斜線逸出非 ASCII 字元（根治 `v1.4.9` 類崩潰）。
   - 掃描建置依賴與 CMake，阻擋誤入 `GPL`/`LGPL`/`AGPL`/`CC-BY-ND`/`NC` 條目。
   - 新增 `:ipc-contract` JUnit 測試 `IcuRegexCompatibilityTest.kt`，確保 `gradlew testDebugUnitTest` 自動攔截該模組內所有正則。
3. **擴充版分層台灣評測基準（`corpus_tw_v2.jsonl` + `bench_tw_corpus.cpp`）**：
   - 保留原 `corpus_tw_200.jsonl` 供歷史橫向比較，新增可重現 `core-engine/tests/gen_corpus_tw_v2.py` 產生 `corpus_tw_v2.jsonl`（全數 `dev` / `holdout` 50/50 盲測分離）。
   - 涵蓋分類：`full_chat`、`full_formal`、`hard_homophone`、`shorthand`、`mixed_en`、`transposition`（Track R）、`numeric_classifier`（支援 `preceding` 游標前文）。
   - `bench_tw_corpus.cpp` 維持對 v1/v2 雙相容，並於 `run_pc_gates.sh` 執行雙報告驗收（核心退化即 FAIL；新增診斷類如 `numeric_classifier` 先建立可量化基線供 Phase 2 驗收提升幅度）。
4. **下載器雙源鏡像與抗量子驗證就緒（`VoiceModelDownloader.kt`）**：
   - `VerifiedFile` 擴充 `mirrorUrls: List<String> = emptyList()` 與選填 `blake3Hex512: String? = null`；下載失敗時自動依序切換鏡像來源（仍強制 HTTPS-only、禁止降級重導、嚴格 `expectedBytes` 與 `SHA-512` 驗證，若提供 `blake3Hex512` 亦同步校驗）。
   - **`ManifestUpdater.kt` 根公鑰安全說明**：`PINNED_ED25519_PK_B64` 與 `PINNED_MLDSA65_PK_B64` 維持空字串 Fail-Closed，**絕不產生臨時私鑰或假公鑰寫入 Git**；由維護者於離線機器執行 `fk_signer keygen` 後再釘入正式公鑰。

---

### Phase 2：C++ 零拷貝核心升級（`FK_ABI_VERSION` `2 → 3`）
1. **擴充 `.fkdict` 種類與熱掛載 SPI**：
   - `fkdict_reader.hpp` 擴充 `kind`（向下相容 `format_version = 1`）：
     - `kind = 4`：`TopicPack`（可選主題詞包：詞條、讀音、權重、保護旗標）
     - `kind = 5`：`DictPatch`（宣告式錯詞熱修：加詞／調權／降權／封鎖，僅數 KB）
     - `kind = 6`：`NgramTable`（緊湊量化 Bigram/Trigram 統計表，含 `chat` / `formal` 雙權重）
   - 新增 API：`fk_engine_mount_pack()`、`fk_engine_unmount_pack()`、`fk_engine_apply_dictpatch()`、`fk_engine_set_style_profile()`、`fk_engine_get_nbest()`。
   - `payload_sha256` 完整性快驗僅於 `:app-settings` 掛載／審計模式呼叫，不放進 `:ime` 熱路徑。
2. **純演算法解碼強化（100% 淨室 C++20）**：
   - **數字＋量詞語境選字**：從 `setPrecedingContext()` 解析數字尾碼、位數級距與關鍵詞（如 `第 + 數字`），以 `< 50 KB` 唯讀靜態表調整 `巷/號/樓/段/項/筆/比/版/元/歲` 等分數。
   - **2D 觸控座標軟性鄰鍵容錯**：啟用 `fk_key_event_t` 已預留之 `FK_FLAG_HAS_COORDS`（`norm_x`, `norm_y`），僅在正常查詞失敗或低分時觸發單鍵鄰鍵備選分支，絕不搶合法音節與簡拼 Top-1。
   - **變調與口語推導表**：於 `lexicon-pipeline/` 基於 MIT `McBopomofo` `data.txt` 規則推導「一／不」變調與常見輕聲讀音列。
   - **輕量 `Bigram/Trigram` 統計層**：嚴格只使用寬鬆可商用台灣語料建表，唯讀 `mmap` 零髒頁，支援 `均衡 / 聊天口語 / 書面正式` 權重切換。
3. **維運後台與輕量包回滾閉環**：
   - `admin-console` 補齊 `dictpatch` / `topic_pack` / `ngram_pack` 發版表單；`:app-settings` 顯示來源網址、授權標籤、`BLAKE3`／`SHA-512` 與 1 秒回滾上一版按鈕。

---

### Phase 3：個人學習透明度、Per-App 語境與診斷指標
1. **`user_db.hpp` 與 `EncryptedUserDb.kt` 對齊＋單筆管理**：
   - `InMemoryUserDb.schemaVersion()` 升對齊至 `2`；評估 `kMaxEntries` 可調上限（`4096 → 8192` + LRU/頻率衰減）。
   - 於 `EncryptedVaultSection`（`FLAG_SECURE`）新增已學詞彙檢視／搜尋／單筆刪除，並支援候選列長按「忘記此學習權重」。
2. **Per-App RAM-only 記憶擴充**：
   - 在 `v1.4.13` `perAppLanguageMemory` 上擴充 `聊天口語` / `書面正式` 風格記憶（僅存 RAM、裝甲 App 不讀寫不套用）。
3. **輸入微體驗與診斷擴充**：
   - 新增「未完成音節顯示原始按鍵」開關（預設關）。
   - `PerfHudView`／`ZeroPiiDebugSection` 補齊純數值指標：`active_packs_count`、`dictpatch_version`、`rerank_p95_us`、`rerank_fallback_count`、`ngram_hit_rate_permille`。
   - `.keyboardwanderbak` 預留未知欄位保留機制，確保未來桌面端／iOS 互通。

---

### Phase 4：`:offline_ai` 可選語意重排與 Stage 2 iOS 對齊
1. **`OfflineRerankService`（嚴格隔離於 `:offline_ai`）**：
   - 新增 `IRerankService.aidl`，**零新 SDK**——直接複用既有 `sherpa-onnx` / ORT `1.28.2` 與 `v1.4.8` 的 `ort_cpu_mobile.config`（`disable_prepacking=1`、`disable_kleidiai=1`、`allow_spinning=0`）。
   - **觸發條件**：預設關閉、可選下載（目標 `int8 <= 35–60 MB` 寬鬆授權權重）；僅在 `!armorActive && !isPasswordField && isUserUnlocked` 且停頓 `>= 200 ms` 或長句送出前送出最多 `64` 字前文與 Top-8 N-best。
   - **硬逾時保護**：`rerank_nonce` 單調遞增＋`80–120 ms` 硬逾時；逾時、繼續打字或 `TRIM_MEMORY_RUNNING_LOW` 立即丟棄結果並退回 C++ 統計 Top-1。
   - **原則**：只重排合法候選、不憑空改字；個人 `SQLCipher` 強記憶優先權高於模型。
2. **非破壞性離線補標點建議**：不強制竄改 `Enter` 輸出，僅提供選用一鍵補標點預覽（排除網址、程式碼與短句聊天）。
3. **Stage 2 iOS 40 MB 對齊**：所有新增 `core-engine` 結構與 `.fkdict` 維持純 C++20 交叉編譯 `.xcframework`；iOS `KeyboardExtension` 僅 `mmap(PROT_READ)` 靜態詞庫與輕量疊加包，重排不進鍵盤擴充。

---

## 4. Phase 1 實測結果與基準數據（2026-12-21）

### 4.1 驗證結果
* `python scripts/verify_repo_hygiene.py` → **PASS**（3/3 授權通知檔 SHA-256 一致、7 項受追蹤依賴與授權表清潔、11 組主程式正則全數 Android-ICU4C 相容）。
* `gradlew :ipc-contract:testDebugUnitTest :app-settings:testDebugUnitTest :ime:testDebugUnitTest :app:verifyStage0Isolation` → **BUILD SUCCESSFUL**（Gate 4A/4B/4C1/4C2/4C3 全數 PASS；318 `.class` 0 禁用參照；14 個 ELF 皆 >= 16 KB 對齊）。
* `bash core-engine/tests/run_pc_gates.sh` → `test_keyboard_wander_core` **0 failures**、0 網路符號；`corpus_tw_200.jsonl` 維持 **PASS**（字準率 `96.79%`、整句 `79.00%`、簡拼 Top-3 `90.00%`、混英 Top-3 `98.00%`、`p99 = 146 µs`、詞庫髒頁 `0 KB`）。

### 4.2 新版 340 句分層基準 `corpus_tw_v2.jsonl`（Phase 1 基線 → Phase 2A 實測對比）

| 指標類別 | Phase 1 基線 | **Phase 2A 實測** | 備註 |
| :--- | :---: | :---: | :--- |
| `Full Zhuyin Char Acc` | `94.08%` | **`94.15%`** | 修正 `bench_tw_corpus` `committed_accum` 後 `full_x_003` 恢復通過 |
| `Full Zhuyin Sent Top1` | `72.14% (101/140)` | **`72.86% (102/140)`** | `chat = 75.83% (91/120)`、`formal = 55.00% (11/20)`（待 Phase 2B N-gram 提升） |
| `Hard Homophone Top1` | `87.50% (35/40)` | **`87.50% (35/40)`** | 待 Phase 2B 輕量 Bigram 統計層解決 |
| `Track R Swap Top-3` | `66.67% (20/30)` | **`80.00% (24/30, Top1=24)`** | 確認 `e;j + Space` 提交 `光` 為預期契約；剩餘如 `igj (喔十五)` 屬保護多字詞規則 |
| **`Numeric Class. Top-3 / Top-1`** | `86.67% (26/30, Top1=17)` | **`100.00% (30/30, Top1=30)`** | 淨室 [numeric_classifier.hpp](../../core-engine/src/numeric_classifier.hpp) 全面命中 `dev + holdout` |
| `p99` 延遲 / `Dict Dirty` | `153 µs` / `0 KB` | **`165 µs` / `0 KB`** | `Total Private_Dirty = 1,280 KB`、`Cold start = 3.19 ms` |

*(Phase 2A 已落地：`FK_ABI_VERSION = 3`、`fkdict kind = 4/5/6`、[overlay_dict.hpp](../../core-engine/src/overlay_dict.hpp)、[build_overlay_fkdict.py](../../lexicon-pipeline/build_overlay_fkdict.py)、`mountPack`/`unmountPack`/`applyDictPatch`/`setStyleProfile`/`getNBest` 與 `:core-ffi` JNI 橋接。)*

*(Phase 2B 已落地：`FK_ABI_VERSION = 4`、`kind = 6` [ngram_table.hpp](../../core-engine/src/ngram_table.hpp)＋有界 Bigram Lattice DP、[build_ngram_fkdict.py](../../lexicon-pipeline/build_ngram_fkdict.py)（MIT `associated-phrases-v2.txt` 實測產出 2,260 條邊 / `54,304 B`）、[build_sandhi_rules.py](../../lexicon-pipeline/build_sandhi_rules.py)（MIT `data.txt` 實測衍生 500 條變調 / `15,512 B`）、`:ime` [OverlayPackMountRegistry.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/OverlayPackMountRegistry.kt)（僅於 `isUserUnlocked` 後唯讀掛載 CE `filesDir/packs/`，BFU 安全），以及 `admin-console` 宣告式資源包欄位與 4 項新 Zero-PII 數值指標。注：本階段刻意不以評測集逆向塞詞；`formal 55%` → `85%+` 待日後彙整大規模純寬鬆授權台灣語料餵入 `build_ngram_fkdict.py --tsv` 即可無痛掛載。)*

*(Phase 3 已落地：`FK_ABI_VERSION = 5`、`user_db.hpp` `schemaVersion() = 2` / `kMaxEntries = 8192` ＋ `fk_engine_remove_user_boost`（裝甲態禁改）、`EncryptedUserDb.queryBoosts`/`deleteBoost`（參數化 SQL）、`EncryptedVaultSection`（`FLAG_SECURE`）單筆已學詞彙檢視與忘記 UI（返回 `:ime` 偵測 `dbStamp` 變更即自動重載記憶體 boosts）、`PerAppInputStateCache` 擴充 RAM-only `styleProfile`（`均衡/聊天/書面`）並接入 `engine.setStyleProfile()`、`PerfMetricsFormatter`/`ZeroPiiDebugSection` 顯示 4 項新指標，以及 `CandidateBarView` 長按忘記學習權重與 `TopToolbarView` `均/聊/書` 風格切換鈕。)*

*(Phase 3B 已落地：`:ipc-contract` [KeyboardWanderBackupCodec.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderBackupCodec.kt) 保留未知頂層 JSON 欄位（上限 64 鍵 / 64 KB 且禁止覆寫已知欄位，供未來桌面／iOS 備份互通）；`:app-settings` 新增 [OverlayPackStore.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/OverlayPackStore.kt) 與 [OverlayPacksSection.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/OverlayPacksSection.kt)（SAF 本機匯入 `.fkdict`、嚴格 `FKDICT01` 標頭 + `min_abi_version <= 6` + 邊界 + `payload_sha256[8]` 完整性校驗、顯示 `BLAKE3-512` / `SHA-512` 前綴、來源／授權標籤、`.prev` 一鍵可逆回滾與移除，上限 8 個主題包）；`:ime` [OverlayPackMountRegistry.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/OverlayPackMountRegistry.kt) 新增輕量 `computeStamp()`，於 `onStartInputView()` 偵測變更即背景熱重載或卸載疊加包。)*

*(Phase 3C 已落地：`FK_ABI_VERSION = 6`；[symspell_engine.hpp](../../core-engine/src/symspell_engine.hpp) 啟用 `FK_FLAG_HAS_COORDS` 2D 觸控座標鄰鍵精準備援（`lookupSpatialNeighbor`，僅在英文模式查無精準詞且有合法 `[0,1]` 座標時啟動，絕不搶合法精準詞或注音 Top-1）；[ngram_table.hpp](../../core-engine/src/ngram_table.hpp) 補齊零個資 `ngram_hit_rate_permille` 統計指標並貫通 C ABI / JNI / `PerfMetricsFormatter` / `ZeroPiiDebugSection` / `admin-console` `worker.js`；`:ime` 新增純 Kotlin 非破壞性離線補標點建議器 [OfflinePunctuationSuggester.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/OfflinePunctuationSuggester.kt)（預設不介入 `Enter`，嚴格過濾裝甲／密碼／網址／程式碼／短句聊天）。)*

*(Phase 3D 已落地：`KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION = 15`，新增兩項預設關閉開關 `zhuyinShowRawKeys`（未完成音節於注音預覽條附加顯示原始按鍵，絕不改變送出內容）與 `offlinePunctSuggestEnabled`（於候選列前置非破壞性一鍵 `補「。」／補「？」` 提示 chip，僅點擊插入、絕不改寫 `Enter`），接線至 [ErgonomicsAndGesturesSection.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/ErgonomicsAndGesturesSection.kt) 與 [KeyboardWanderImeService.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 並補齊 `v14→v15` 遷移單元測試。至此所有不依賴外部語料／離線私鑰／實機裝置的系統強化規劃項目皆已 100% 落地。)*

*(Phase 4 基礎骨架已落地：`IRerankService.aidl` / `IRerankCallback.aidl`、[RerankContract.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/RerankContract.kt)（64 字裁切、嚴格雙射排列驗證、單調 `nonce`＋`100 ms` 硬逾時）與 `:offline_ai` [OfflineRerankService.kt](../../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineRerankService.kt)（零新 SDK、未裝模型時回 `onSkipped("model_not_installed")`、零非寬鬆權重打包、Manifest 與 `consumer-rules.pro` 隔離保留）。待日後取得寬鬆授權 `int8` 模型時再接入 `libonnxruntime.so` 推論。)*
