# Android 封測期工程基線、版本矩陣、架構內購與防回歸百科

> **文件定位**：本文件為 **鍵盤漫遊（Keyboard-Wander）** 在 **Android Google Play 封閉測試（Closed Testing）** 階段的單一完整參考手冊，涵蓋版本號與依賴矩陣、三行程架構、跨行程契約與 Play Billing 內購（加購／自願贊助）規格、資料資產清冊、已實作功能、工程與資安紅線、專案進度漂移，以及歷史已修 Bug、系統衝突與防復發守則。
> **使用原則**：凡未來提交任何新功能、修改建置／依賴／IPC／UI，或進行除錯時，必先參照本文件與 [AGENTS.md](../AGENTS.md)，嚴防重複踩雷或破壞物理隔離紅線。（現行基線：`v1.5.94 / versionCode 173 / Prefs schema 38`，已開啟 `kw.multilingual=true` 整合 M0–M4 **15 國亞歐語系 · 18 種版面**離線鍵盤＋**19 國 App 介面**自動跟隨系統語言＋Google `Mozc` `FKDICT01 kind=7` 詞庫＋5 語長按滑選快選膠囊＋**19 語系商店頁與宣傳圖包（另附東南亞／港澳 2 組自訂商店頁圖包）**，含 `ABI v7` / `EncryptedUserDb v3` / 9 層統一權重 `CompositeLanguageModel` / 純文字外部個人字典匯入 [07-External-Dictionary-Format-Spec.md](./07-External-Dictionary-Format-Spec.md) / 新手引導卡片精靈 [09-Post-Install-Onboarding-Card-Wizard.md](./09-Post-Install-Onboarding-Card-Wizard.md) / 光學字心與分排觸控補償 [10-Dev-Touch-Lab-and-Ergonomic-Touch-Bias.md](./10-Dev-Touch-Lab-and-Ergonomic-Touch-Bias.md)，Phase 1–3D 強化詳見 [06-System-Hardening-Architecture-and-Progress.md](./06-System-Hardening-Architecture-and-Progress.md)）

---

## 專案快照與品牌識別總覽

| 項目 | 現行封測基線值 |
| :--- | :--- |
| **適用階段** | Android Google Play 封閉測試（Closed Testing Baseline） |
| **快照日期** | `2027-01-03` |
| **Git 基準版本** | `v1.5.94 / 173`（`v1.4.21 / 78` 以後之 Phase 1–3D 系統強化與審查修復見 [06-System-Hardening-Architecture-and-Progress.md](./06-System-Hardening-Architecture-and-Progress.md)） |
| **套件識別碼（永久鎖定）** | `com.keyboardwander.ime` |
| **現行版號** | `versionName = "1.5.94"` ／ `versionCode = 173` |
| **Store Listing 應用程式名稱** | 繁中 `鍵盤漫遊 Keyboard-Wander 注音輸入法`｜英文 `Keyboard-Wander Keyboard`（共 19 語系商店頁與圖包，另附東南亞／港澳 2 組自訂商店頁圖包） |
| **Store 類別與分級** | 工具（Tools）｜普遍級（Everyone / IARC 3+） |
| **官網與更新總機** | `https://keyboardwander.kiliancraft.com`（隱私 `/privacy`、條款 `/terms`、聯絡 `/#contact`、更新清單 `/manifest.json`） |
| **單人維運後台（Zero Trust）** | `https://keyboardwander-admin.kiliancraft.com`（`ACCESS_TEAM_DOMAIN = otter-labs.cloudflareaccess.com`、`ACCESS_AUD = 7e1f6d90660cf9555972533613a344818e32d16e42dd44b792dbd16d59279b95`） |
| **Cloudflare 資源識別** | Worker `keyboardwander-ops-worker`（`compatibility_date = 2026-05-04`）｜Admin Worker `keyboardwander-admin`（Service Binding `OPS_WORKER`）｜D1 `keyboardwander-zero-pii-ops`（`database_id = 4ecfb1d2-d817-4706-a683-0057f4724358`）｜R2 `keyboardwander-packs` |
| **客服信箱與原始碼倉儲** | `keyboardwander@kiliancraft.com`｜GitHub `galaxy-luke/keyboardwander` |

### 品牌與識別演進紀錄（避免舊名稱殘留衝突）

| 時期 | 品牌名 | Application ID / 備份副檔名 / 網域 | 版本區間與關鍵 Commit |
| :--- | :--- | :--- | :--- |
| **早期開發期** | `FongKey` | `com.fongkey.ime` / `.fongkeybak` | `v0.6.0`（`5380a21`）～ `v1.3.0-android-release-ready`（`c704de7`） |
| **過渡更名期** | `FengKey`（風之鍵盤） | `com.fengkey.ime` / `feng543-workshop.com` | `v1.3.0-fengkey-launch`（`2b89f09`） |
| **現行永久鎖定** | **`Keyboard-Wander`（鍵盤漫遊）** | **`com.keyboardwander.ime`** / **`.keyboardwanderbak`** / **`keyboardwander.kiliancraft.com`** | `43373b0` 起至今 **`v1.5.94 (173)`** |

---

## 第一章：完整版本號矩陣、開發工具鏈與發行沿革

### 1.1 建置環境與工具鏈版本

| 工具／設定 | 精確版本與配置值 |
| :--- | :--- |
| **JDK** | `Temurin-17`（`17.0.21.1+2`，經 `JAVA_HOME` 設定） |
| **Gradle** | `9.9.4`（已附官方 SHA-256 校驗之 `./gradlew` / `.\gradlew.bat` Wrapper） |
| **`gradle.properties`** | `org.gradle.jvmargs=-Xmx3072m -Dfile.encoding=UTF-8`、`org.gradle.parallel=true`、`org.gradle.caching=true`、`android.useAndroidX=true`、`android.nonTransitiveRClass=true`、`kotlin.code.style=official` |
| **Android Gradle Plugin (AGP)** | `9.5.3`（採用 AGP 內建 Kotlin、`JvmTarget.JVM_17`，**不再宣告 `org.jetbrains.kotlin.android` 外掛**） |
| **Android SDK Level** | `minSdk = 28`（Android 9+）、`compileSdk = 37`、`targetSdk = 37`（Android 17） |
| **NDK / CMake / C++** | NDK `30.0.16248370`、CMake `3.20+`（Gradle `3.22.1+`）、`ANDROID_STL=c++_static`、C++20、ABI `arm64-v8a` + `x86_64` |
| **原生 ELF 編譯／對齊旗標** | `-O2 -fvisibility=hidden -ffunction-sections -fdata-sections`；連結旗標 `-Wl,-z,max-page-size=16384 -Wl,--gc-sections`；Release `debugSymbolLevel = "SYMBOL_TABLE"` |
| **維運後台工具鏈** | Node.js `22.19+`、`wrangler ^4.177.0`、Cloudflare Workers `compatibility_date = "2026-05-04"` |
| **實機驗證參考機型** | `POCO F7 Pro`（註記於 [verify_device_gates.ps1](../scripts/verify_device_gates.ps1)） |

### 1.2 Android 全模組第三方依賴精確版本表

| 依賴套件／AAR | 精確版本 | 所屬 Gradle 模組 | 授權／備註 |
| :--- | :---: | :--- | :--- |
| `net.zetetic:sqlcipher-android` | **`4.22.0`** | `:ipc-contract` | BSD-style（AES-256-CBC + HMAC-SHA512 本地加密資料庫） |
| `androidx.sqlite:sqlite` | **`2.7.1`** | `:ipc-contract` | Apache-2.0 |
| `com.android.billingclient:billing` | **`9.2.1`** | `:app-settings` | Google Play Billing（僅限主程式設定頁使用） |
| `sherpa-onnx`（預建 AAR） | **`2.0.4`** | `:sherpa-onnx-prebuilt` → `:offline_ai` | Apache-2.0（`sherpa-onnx-2.0.4.aar`；`:app` 排除 `libsherpa-onnx-c/cxx-api.so`） |
| `com.google.mlkit:digital-ink-recognition` | **`19.0.0`** | `:offline_ai` | Google ML Kit ToS（16 KB ELF 對齊，嚴格隔離於 `:offline_ai`） |
| `com.google.mlkit:translate` | **`17.0.3`** | `:offline_ai` | Google ML Kit ToS（嚴格隔離於 `:offline_ai`） |
| `com.google.mlkit:common` | **`18.11.1`** | `:offline_ai` | Google ML Kit ToS（Clearcut `datatransport` 元件已於 Manifest 移除） |
| `androidx.work:work-runtime` | **`2.12.0`** | `:offline_ai`（以 `api` 暴露給 `:app`） | Apache-2.0（`KeyboardWanderApplication` 實作延遲 `Configuration.Provider`） |
| `junit:junit` | `4.13.2` | `:ime`、`:app-settings`、`:ipc-contract` (`testImplementation`) | EPL-1.0（純開發期 JVM 測試） |
| `org.json:json` | `20261213` | `:ipc-contract` (`testImplementation`) | JSON License（純開發期 JVM 測試） |
| `com.github.triplet.play`（選用） | **`4.1.2`** | `:app`（僅限建置期且服務帳號 JSON 存在時套用） | MIT（已接上 `publishReleaseBundle.dependsOn("verifyReleaseIsolation")`） |

### 1.3 C++ `third_party/` 五大開源子倉庫精確版本

| 子倉庫目錄 | 鎖定 Tag / 版本 | Git Commit SHA | 提交日期 | 授權條款 |
| :--- | :--- | :---: | :---: | :--- |
| `third_party/McBopomofo` | `HEAD`（無 tag） | `f7e5c1c` | `2026-12-12` | `MIT` |
| `third_party/OpenCC` | `HEAD`（含 `marisa-trie v0.3.1`） | `4a864b3` | `2026-12-11` | `Apache-2.0` / `BSD-2-Clause` |
| `third_party/libsodium` | `1.0.20-RELEASE` | `9511c98` | `2024-05-25` | `ISC` |
| `third_party/BLAKE3` | `1.5.5` | `81f772a` | `2024-11-26` | `Apache-2.0` / `CC0-1.0` |
| `third_party/liboqs` | `0.12.0`（`ML-DSA-65`） | `f4b9622` | `2024-12-09` | `MIT` |

### 1.4 內部協定、Schema 與二進位格式版本表

| 契約／格式名稱 | 定義位置 | 現行版本 | 格式規格與升版遷移規則 |
| :--- | :--- | :---: | :--- |
| **C Engine ABI** | [keyboard_wander_core.h](../core-engine/include/keyboard_wander_core.h) | **`FK_ABI_VERSION = 7`** | 結構體大小與版本雙重校驗；`v2` V1.1 分段改詞、`v3` `TopicPack`/`DictPatch`/`get_nbest`、`v4` `NgramTable` (`kind=6`) 雙風格 Bigram DP、`v5`（Phase 3）新增 `fk_engine_remove_user_boost` 單筆忘記學習權重、`v6`（Phase 3C）新增 `fk_metrics_t.ngram_hit_rate_permille`、`v7`（`v1.5.3`）新增 `fk_engine_set_user_phrases` / `fk_engine_clear_user_phrases` 加密來源記憶體個人詞庫。 |
| **零拷貝二進位詞庫** | [fkdict_reader.hpp](../core-engine/src/fkdict_reader.hpp) | **`format_version = 1`** | Magic `FKDICT01`、固定 `64 bytes` 標頭、`kind = 1`（Shorthand）/ `2`（SymSpellEn）/ `3`（Pinyin）/ `4`（TopicPack）/ `5`（DictPatch）/ `6`（NgramTable）/ `7`（JaKanjiDict）。 |
| **跨行程偏好設定** | [KeyboardWanderPrefs.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt) | **`CURRENT_SCHEMA_VERSION = 38`** | 遷移實碼：`schema < 15` 涵蓋防殼留白、口語標點、每 App 記憶與縫隙感測；`schema 16..38` 依序演進：移除 `keyHitInsetPercent` 改以物理 `keyGapDp`/`rowGapDp` 與縫隙感測取代、離線語音整併為中階（`X-ASR`）／旗艦（`Qwen3-ASR`）雙檔、新增語音退格糾錯自動學習、26 套 WCAG 深淺主題、單手／浮動三模式獨立調整、長按 4 區膠囊與雙向滑動、36 點空間觸控偏置校正（`±6.0 dp`）、預設 `bottomOffsetDp = 0 dp`、光學字心與分排垂直偏移補償＋大千 41 合法下一鍵邊界重力、手寫筆畫預設主題亮色 10 色色塊、`v30` 英文鍵盤預設統一 WYSIWYG「右上大小寫上滑／右下符號下滑」、`v31` 像素動畫預設由常駐 `-1` 遷移為播完停 1 秒自動關閉（`0`）、`v32` 一般使用者預設開啟內建安全點陣動畫（獨立 25% 機率）並與 `pixelBoardPushEnabled`（預設關閉）分離、`v33`（`v1.5.78` 開啟 `kw.multilingual=true`，預設 0 勾選零干擾）新增 `enabledExtLangsCsv`／`activeExtLang`、`v34`（`v1.5.80`）新增 `quickLangCapsuleCsv`（預設 `zh_tw,zh_cn,en`，上限 5 語）、`v35`（`v1.5.81`）新增 `appUiLanguage`（19 國 App 介面，自動跟隨系統語言）、`v36`（`v1.5.87`）新增 `hideZhuyinPeriodKey`（預設 `true`，隱藏 4 套注音底排 `[。]` 並加寬置中空白鍵、`[，]` 右下與下滑改為快速 `。`，關閉即恢復 `[。]` 與麥克風下滑）、`v37`（`v1.5.90`）調整八向十字預設（`↖ 隱身`／`↗ 翻譯`／`→ 手寫`／`↓ 剪貼`）、`v38`（`v1.5.92`）調整按鍵預設間隙為左右 **`5 dp`**／上下 **`6 dp`**（`schema < 38` 且仍為舊預設 `(3, 5)` 時自動遷移，保留自訂值）。 |
| **語音 IPC 協定** | [VoiceContract.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/VoiceContract.kt) | **`PROTOCOL_VERSION = 5`** | 狀態 `0..5`（含手動 `4` 與靜默超時 `5`）、Phase `0/1`、錯誤碼 `1..5`、計量間隔 `60ms`/`40ms`、倒數窗 `3,500ms`；`v5` 新增 `startSession(..., speechLocale, ...)` 依當前鍵盤語系切換 Google 系統語音。 |
| **加密換機備份** | [KeyboardWanderBackupCodec.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderBackupCodec.kt) | **`SCHEMA_VERSION = 1`** | `.keyboardwanderbak`：56B `FKBAK01` AAD + Argon2id + XChaCha20-Poly1305 + 16B MAC，固定額外開銷 `FK_BACKUP_OVERHEAD_BYTES = 72`。 |
| **個人加密資料庫** | [EncryptedUserDb.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/EncryptedUserDb.kt) | **`SCHEMA_VERSION = 3`** | `fk_user.db`（AES-256）；核心 `InMemoryUserDb.kMaxEntries = 8,192`（Phase 3 提升並支援單筆忘記）、`500` 筆快捷（trigger ≤ 32、expansion ≤ 512）；`v3`（`v1.5.3`）新增 `user_phrase` 資料表（上限 `MAX_USER_PHRASES = 10,000`、`MAX_USER_PHRASES_UTF8_BYTES = 1,900,000`）與外部純文字字典匯入轉接器（詳見 [07-External-Dictionary-Format-Spec.md](./07-External-Dictionary-Format-Spec.md)）。 |
| **Zero-PII Debug 報表** | [worker.js](../admin-console/src/worker.js) | **`keyboardwander-zero-pii-v1`** | 上限 `16 KB` JSON；Worker 僅白名單保留 `17` 個純數值指標欄位（原 12 個＋`active_packs`、`dictpatch_loaded`、`ngram_loaded`、`style_profile`、`ngram_hit_rate_permille`）。 |

### 1.5 App 完整版本演進里程碑（`versionCode 19 → 141`）

| 階段 | `versionCode` | `versionName` | 核心交付與修正里程碑 |
| :--- | :---: | :--- | :--- |
| **Stage 0 基礎建設** | `19`–`23` | `0.6.0`–`0.6.4` | 初始硬體隔離版、候選池 `init` NPE 修復、全螢幕手寫高度修復、SHA-512 語音包下載器、3 態 Shift、Enter 情境圖示 |
| **Stage 0 互動成型** | `24`–`28` | `0.7.0`–`0.9.0` | 雙欄 AES-GCM 剪貼與離線翻譯、`4×10` 網格、`4/5` 向十字快捷、隱身模式、3×4 注音、CC0 2.9 萬字五筆畫、圓角滑桿 |
| **Stage 0 效能封板** | `30`–`34` | `0.9.1`–`0.9.5` | 真鍵盤 4 邊拖拉 + 8 向十字、手寫 GPU 零 Path 優化與高筆畫修復、BFU Direct Boot / Release `HIDE_OVERLAY_WINDOWS` / 翻譯競態收尾 |
| **Stage 1A 加密拼音** | `35`–`40` | `1.0.0`–`1.0.5` | `SQLCipher` UserDb、Argon2id `.fongkeybak`、零拷貝全拼／雙拼／11 模糊音、斷點續傳下載、高對比自製切換鈕、SQLCipher `PRAGMA` 修復 |
| **Stage 1B 全能輸入** | `41`–`43` | `1.1.0`–`1.1.2` | 倚天 26／許氏 26、純離線 Emoji／顏文字、英文與注音三配置滑打、雙擎語音、金融自動裝甲、英文原字防誤改 |
| **Stage 1C 抗量子維運** | `44` | `1.2.0-stage1c` | `BLAKE3-512 + SHA-512`、`Ed25519 + NIST ML-DSA-65`、`fk_signer`、Cloudflare 後台、Zero-PII Debug、設定頁分段控制條 |
| **封測上架與更名** | `45` | `1.3.0` | Release-Ready 資安審計修復、更名 `Keyboard-Wander`（`com.keyboardwander.ime`）、`基本｜進階｜教學｜贊助` 4 分頁重構、高對比收音膠囊、主執行緒零卡頓優化 |
| **工具鏈與 Billing 升級** | `46`–`47` | `1.3.1`–`1.3.2` | SDK 36 + Billing 8.3.0 → **AGP 9.5.3 + Gradle 9.6 + SDK 37 + NDK 30 + Play Billing 9.2.1 + SQLCipher 4.22.0** |
| **封測穩定化迭代** | `48`–`55` | `1.3.3`–`1.3.10` | Billing 競態與 API 37 挖孔、候選膠囊寬度與等化器動態、語音拆解與靜默超時修正、顯式引擎確認 UI、語音 IPC 重綁與精靈即時更新、Toast/Dialog 防連點、R8 ML Kit/Room 建構子保留、WorkManager/IPC 加固 |
| **按鍵防誤觸優化** | `56` | `1.3.11` | 可調式不可見按鍵命中區內縮（預設 `5%`，`0..20%`）與防滑動遲滯 [KeyHitResolver.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyHitResolver.kt)、官網同步 |
| **V1.1 全面升級** | `57` | `1.4.0` | 根治語音連切／播片凍結與關閉後打字累格（`acdd14e`）、移除 `[中/En]` 保護框統一由 `keyHitInsetPercent` 控制（`57e2cbf`）、大千聲韻母按反容錯 Track R ＋ `ReadingGrid` 長句分段改詞與可點擊浮動注音條 ＋ 首碼 1～2 字上下文習慣關聯 `ctx2`/`ctx1`（ABI v2、Prefs v11、`23ed8de`–`be3fb1a`）、深度 Code Review P0–P2 硬化修復（`9daa2f2`） |
| **語音介面優化** | `58` | `1.4.1` | 固定語音收音狀態文字為「即時轉譯中」消除跳動、右側收音膠囊升級為 11 條細密純白流動波紋（靜音平整基線＋收音高動態行進波）與單測驗證 [VoiceBarView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceBarView.kt) |
| **語音穩健＋官網改版** | `59` | `1.4.2` | 根治語音偶發停頓／換色系後無法收音／動態波紋失效、新增官網與問題回報入口（A+B 組合）、海鹽薄荷淺色商店素材與官網改版上線（`48be74e`，詳見 `§8.5`） |
| **雙軸審查硬化** | `60` | `1.4.3` | 啟動逾時重綁改配新單調序號並先 `killAudioSession`、離線 Whisper/Zipformer 接上自適應環境底噪 `computeAdaptivePcmLevel`、強化 `GoogleSystemSpeechBridge` 雙看門狗與 `onEndOfSpeech` 停滯恢復、翻譯模式波紋脈衝、抽出 `OfficialLinksSection`（`/privacy`、`/terms` 乾淨網址）並全面合規 `SettingsFeedbackGuard` 與診斷彈窗限高量測（`d6ef767`） |
| **左右防殼留白** | `61` | `1.4.4` | 新增預設 `8 dp`、可調 `0..20 dp` 左右防手機殼對稱保護留白（Schema v12 `sideEdgePaddingDp`），統一對齊鍵盤主體、工具列、候選列、語音條、翻譯條、緊湊條與浮動注音膠囊並維持滿版底色無缺口，疊加單手模式邊距且同步納入 `displayCutout` 與 `28 dp` 邊緣手勢排除區＋設定頁滑桿與即時預覽（`3334294`） |
| **離線雙擎語音防幻覺** | `62` | `1.4.5` | 根治離線雙擎（`離線·雙`）預覽正確但確認後被 Whisper 覆寫成無關字／重複幻覺問題：新增 `VoiceTranscriptGuard` 括號雜訊標籤清洗與重複迴圈偵測、短詞／短語音（`< 5` 字或 `< 1.2s`）直出 Zipformer、PCM 靜音裁切（`VoiceAudioMeter.findActiveSpeechRange`）、`:ime` OpenCC 後同語系對帳守門，並補齊 `VoiceSessionController` 非同步 `utteranceId` 排序防覆寫與翻譯模式草稿提交 |
| **3 階離線語音＋4 dp 邊距** | `63` | `1.4.6` | 升級為 **3 階單引擎離線語音**（附優勢說明並自動清除舊 v1.4.x 語音包）：`Zipformer-CTC 2025`（~350 MB，Apache-2.0）、`Whisper-small int8`（~358 MB，MIT）、`FireRedASR2-CTC zh_en`（~740 MB，Apache-2.0）；左右防誤觸邊距預設收窄為 `4 dp`（Schema v13 遷移保留自訂值）；完成全量 Code Review 加固（`038ca7d`） |
| **打字流暢＋語音深度加固** | `64` | `1.4.7` | 深度稽核並修復打字遲頓與語音辨識問題：`OpenCcBridge` 雙槽快取根治簡體每字雙重重載字典、零配置二分搜尋 `lookupAssocSuffixesFast()` 加速首碼聯想與 `predictNext()`、收斂 `any_reverse_seen_` 與 Track B2 span DP、`:ime` `lastCommittedTail` 快取取代熱路徑 `getTextBeforeCursor(6, 0)` IPC、分離低優先 `dbExecutor`、減少 `TopToolbarView`/`CandidateBarView`/`KeyboardCanvasView`/`VoiceBarView` 冗餘重繪；`:offline_ai` 啟用 ORT `allow_spinning=0`、預覽完成時間自適應冷卻與慢機停用（Whisper/FireRed）、修復 `prewarm` 重置 VAD／`liveBuf` 過早清空／`ambientRms` 污染、Whisper `language_candidates="zh,en,ja,ko"` 與日韓幻覺過濾、`GoogleSystemSpeechBridge` 實例守衛與重試止損、`VoiceSessionController` 世代連線與空最終結果清草稿（僅預熱 `Zipformer-CTC`、3 分鐘、可用 RAM >= 1.5 GB）、`pcm_wipe.cpp` 64-bit 加速、`VoiceModelDownloader` 異步斷線與 HTTP 416 重試（`1c3438b`，87 / 87 JVM 測試通過） |
| **ORT 1.28.2 ARM64 記憶體抑制＋旗艦語音穩定化** | `65` | `1.4.8` | 根治 `sherpa-onnx` v2.0.4 / ORT 1.28.2 ARM64 KleidiAI＋權重預打包導致 FireRedASR2-CTC（`旗艦 ▾`）記憶體暴漲 3.1× 觸發 `Ort::Exception` 異常：`VoiceModelStore` 於 `ort_cpu_mobile.config` 啟用 `session.disable_prepacking=1`、`mlas.disable_kleidiai=1` 與 `allow_spinning=0`（ARM64 記憶體降約 50%、冷啟動提速約 63%，實機 POCO F7 Pro 驗證 `ttft_ms = 1716, rtf_x100 = 20`），補上短語音 `< 150 ms` 補零保護避免 4× Conv2d 下採樣崩潰與異常釋放 `releaseOfflineOnly()`；`OfflineVoiceService` 新增 `modelLoadLatch` 與 `modelErrorEmitted` 消除載入與尾段解碼競態；`VoiceTranscriptGuard.sanitizeCtcText()` 補清 `<sil>` / `<blk>` / `</s>`；新增純零個資 `VoiceErrorClassifier` 與設定頁 `voice_diag` 欄位回報精簡不截斷錯誤碼（`a0822b6`，88 / 88 JVM 測試通過） |
| **修復 Android ICU Regex 導致離線語音 `NoClassDefFoundError`** | `66` | `1.4.9` | 透過 `v1.4.8` `voice_diag`（`tail:NOCLASSD:NoClassDefFoundError:ll0`）與 R8 `mapping.txt` 精準定位並根治 `v1.4.6` 起三階離線語音於實機解碼後全數失敗的致命缺陷：[VoiceTranscriptGuard.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/VoiceTranscriptGuard.kt) 的 `Regex("(?U)\\s+")` 在桌面 OpenJDK 測試通過，但 Android ART 的 ICU4C 正則引擎不支援 `(?U)` 旗標，導致 `<clinit>` 拋出 `PatternSyntaxException` → 後續每次辨識皆噴 `NoClassDefFoundError`；移除 `(?U)` 改以純 Kotlin `collapseUnicodeWhitespace()` 零正則摺疊 Unicode 空白（含 `U+00A0` / `U+3000` / `U+FEFF`）、清除 `BRACKETED_NON_SPEECH_REGEX` 中非 ASCII 字元的無效反斜線逸出（`\（`/`\）`），並於 [VoiceTranscriptGuardTest.kt](../android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/VoiceTranscriptGuardTest.kt) 新增反射守門測試禁止所有正則出現 `(?U)` 或反斜線逸出非 ASCII 字元（`cd0a6d9`，89 / 89 JVM 測試通過） |
| **進階設定即時效能偵測開關與雙進程數值面板** | `67` | `1.4.10` | 於進階設定「抗量子雙簽章更新核驗 ＆ 零個資回報」大項目（[ZeroPiiDebugSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ZeroPiiDebugSection.kt)、[PerfMetricsFormatter.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/PerfMetricsFormatter.kt)）新增預設關閉之「效能偵測開關（即時數值檢視）」：開啟時於設定頁展開純數字零個資即時效能摘要卡（涵蓋 `:ime` 冷啟動／按鍵數／p50・p95・p99 延遲／詞庫 mmap／SQLCipher 層級與 `:offline_ai` 語音引擎／TTFT／RTF／PSS 與 Dirty 記憶體／錯誤診斷碼，附一鍵重新整理）並同步解除 [KeyboardWanderImeService.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) `PerfHudView` 僅限 Debug 版限制（關閉即隱藏並停掉背景執行緒）；[OfflineVoiceService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt) 於成功解碼與失敗時均寫入含 `:offline_ai` `mem_pss_kb` / `mem_dirty_kb` 之零個資 `voice_diag` 快照（`251be9d`，92 / 92 JVM 測試通過） |
| **雙行雙進程即時效能 HUD ＋ Android 17 門檻校正** | `68` | `1.4.11` | 升級 [PerfHudView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/PerfHudView.kt) 為精簡不截斷之雙行雙進程監測列（第 1 行 `:ime` Dirty／Gfx／PSS 與 CPU%；第 2 行即時讀取 `voice_diag` 顯示 `:ai` 引擎／語音狀態／PSS・Dirty 記憶體／TTFT・RTF 或錯誤碼），並將 `:ime` 著色門檻校正為符合 Android 17 基準（`< 80M 綠 / 80–120M 黃 / >= 120M 紅`）；[OfflineVoiceService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt) 於模型載入完成即寫入記憶體快照；新增 [PerfHudViewTest.kt](../android-app/ime/src/test/java/com/keyboardwander/ime/PerfHudViewTest.kt)（`9fd0efa`，94 / 94 JVM 測試通過） |
| **收音穩波紋基線** | `69` | `1.4.12` | 優化 [OfflineVoiceService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt) 離線語音狀態切換：麥克風持續收音期間的 VAD 分段定稿不再切往 `STATE_TRANSCRIBING`，消除紅波紋與 `•••` 閃跳（`719b7bb`）。 |
| **每 App 記憶＋官網分頁** | `70` | `1.4.13` | 新增每 App 中英／繁簡 RAM-only 記憶（`perAppLanguageMemory`）與獨立官方網站分頁（`8faf895`）。 |
| **觸覺音效＋口語標點** | `71` | `1.4.14` | 新增觸覺波形／機械按鍵音效預設（`hapticWaveformMode`、`keySoundProfile`）與離線語音口語標點加密規則引擎（`359e510`）。 |
| **核心強化與詞庫 v3** | `72`–`82` | `1.4.15`–`1.5.3` | 完成 Phase 1–3D 系統強化（`FKDICT01` TopicPack/DictPatch/NgramTable、數字量詞加權、長按忘詞、`均/聊/書` 風格）、`ABI v7` 與 `EncryptedUserDb v3` 加密個人自造詞庫＋`kw-dict-v1` 純文字外部詞庫匯入。 |
| **離線語音整併與版面演化** | `83`–`125` | `1.5.4`–`1.5.46` | 離線語音整併為中階／旗艦雙模型＋語音退格糾錯學習＋8 秒靜音自動切分；移除 `keyHitInsetPercent` 改採實體 `keyGapDp`/`rowGapDp` 與縫隙感測；實作 26 套 WCAG 主題、單手／浮動三模式獨立調整、長按 4 區膠囊、Quick-Flick、直式注音 ruby、36 點空間觸控校正、`bottomOffsetDp = 0 dp` 預設遷移。 |
| **注音引擎精進與新手引導** | `126`–`135` | `1.5.47`–`1.5.56` | 大千四級相鄰鍵修復、無效音節警示、Track R 子音劫持修正與 `evaluateHalfTonedRescue`、單字 bigram chain 學習、9 層統一權重 `CompositeLanguageModel` ＋ `.fkdict` 整句斷詞（Feedback #17）、安裝後卡片精靈（Q4 沿用真實鍵盤拖拉調整）。 |
| **觸控手感大躍進** | `136`–`137` | `1.5.57`–`1.5.58` | 基於實機點擊分佈分析完成三段手感革新：`CornerLegendLayoutMath` 光學字心置中、`KeyHitResolver` 視覺字心錨點＋分排垂直偏移補償＋空白鍵反衰減（`±6.0 dp`）與 `ZhuyinLegalNextKeys` 大千 41 合法下一鍵 `2.0 dp` 邊界重力（`Prefs schema 28`）。 |
| **全面審查硬化與延遲驟降** | `138`–`139` | `1.5.59`–`1.5.60` | 依 2026-12-28 全棧審查報告修復核心 P1/P2（校正精靈旋轉狀態保留列為後續項目）：`evaluateHalfTonedRescue` 改寫為零配置快取堆疊 DP（Gate 2 `p99: 545→166 µs`、`-70%`）、`external` 詞對 `auto` 保持黏著防誤刪、語音規則 64 條上限＋小寫統一、`ManifestUpdater` 每版必存防回滾、Q4 關閉同步收鍵盤、官網移除無 SRI Ko-fi 腳本改純靜態自託管按鈕、隱私權政策補齊 Telegram/Resend 與願望清單保留期、Worker 補 HSTS/Permissions-Policy/BLAKE3-512/PoW 單次消費與 `node:test`；`v1.5.60` 為新手引導 Q4 真實鍵盤拖拉補上深色半透明專注遮罩與置中三步驟導引卡。 |
| **安全點陣圖包入版＋1 MB 上限** | `140` | `1.5.61` | 像素白板內建圖包改為 **100% 原創／公有領域 40 款安全雙寬度動畫**（`safe-v1.kwpixel.json`，移除舊版含 `zelda_triforce` 之 `classic-v1` 內建資產並禁止 `warn`/`risk` 商標與角色入版）、寬版場景貼邊滿幅渲染、圖包安全上限升至 `1 MiB`（`1,048,576 B`），並同步維運後台 D1 `safety_tier` 三層分類控管。 |
| **手寫筆畫 10 色色塊＋預設主題亮色** | `141` | `1.5.62` | 手寫筆畫顏色擴充為 **10 色**（`2×5` 色塊卡片＋目前色徽章＋即時筆跡波形預覽），預設由舊版紫紅改為 **`主題亮色`**（`Prefs schema 29`，遷移舊預設 `1 → 2` 並統一 `resolveHandwritingInkColor` 於半螢幕手寫板、全螢幕疊層與設定頁）。 |
| **統一 WYSIWYG 上下滑手勢＋設定頁浮動字卡搜尋** | `142` | `1.5.63` | 全鍵盤統一「右上＝上滑、右下＝下滑、長按＝多選」規則：注音單角數字鍵 `ㄅ¹..ㄢ⁰` 與所有單角符號鍵全面支援上滑並保留寬容下滑；英文鍵盤（含密碼盤）預設啟用右上反向大小寫（柔和次色上滑）＋右下數字／符號（清晰主色下滑）（`Prefs schema 30`），修復倚天／許氏 26 重複角標；設定頁新增左下角 3.5 秒自動淡化至 `20%` 不透明度（硬底線）之浮動搜尋膠囊與人性化 6 大類階層字卡 Modal（頂部 7 項最常找＋WCAG AA 彩卡＋`ViewOverlay` 精準落地亮框＋API 37 `displayCutout`／預測返回與 API 28–29 IME 自動避讓）。 |
| **設定頁「帶我去」一題一頁問答導覽升級** | `143` | `1.5.64` | 將設定頁左下角浮動鈕更名為 **「帶我去」**（原生向量指南針 `SettingsIcon.COMPASS`，符合 §5.3 De-Emojification）並將閒置可見度調升至 **80%**（`FAB_IDLE_ALPHA = 0.80f`）；彈出層改為**固定高對比淺色紙卡**＋加深遮罩（深色主題一眼區隔），採 **「一題一頁、最多 3 步、每頁最多 6 張大卡」** 連小朋友都看得懂的白話問答樹（移除令人猶豫的雙層常用＋分類），補齊全部 Step 3 單行說明、API 37 內容自適應高度與 RTL 左下挖孔避讓、TalkBack 背景遮蔽與焦點朗讀、修復「關聯字卡自動收合」／「空白區智慧邊界感應」徽章對應與 `ViewOverlay` 釋放洩漏。 |
| **候選字列補齊震動・音效・按壓波紋三感回饋** | `144` | `1.5.65` | 解決封測用戶回報「按候選字沒回饋，適應不了」：複用 `KeyboardCanvasView` 既有 `FeedbackHelper`（零重複 `SoundPool`／執行緒），點擊候選詞、關聯字與清空確認／取消鈕跟隨全域震動／音效設定與語音靜音旗標（`suppressKeySound`），長按學習／忘記同步觸覺回饋並停用卡片系統預設震動音效以避免設定關閉時誤觸；卡片與確認按鈕包裹 WCAG 線性亮度自適應 `RippleDrawable`（含複用與隱藏時 `jumpToCurrentState()` 防殘影）；修正 `KEY_SELECT_CANDIDATE` 改回 `resp.consumed` 與無 `InputConnection` 防誤震動，維持橫向滑動零誤觸。 |
| **2026-12-29 審查 P2 硬化與體驗微修** | `145` | `1.5.66` | 依 `2026-12-29-code-review-report.md` 修復：`ManifestUpdater` 雲端像素包上限對齊 `1 MiB`、`publishReleaseBundle` 強制接上 `verifyReleaseIsolation`、後台 `build-pack` 預設嚴格只取 `safe` 並驗證白名單授權與 `safety_tier`、移除公開 repo 舊版 `classic-v1.kwpixel.json` 並納入 `verify_repo_hygiene.py` 黑名單守門；修復新手引導 Q4「不調整」改走 `skipHeight()` 與大千注音 `'ㄇ'` 補齊 `'ㄜ'`；同步 3 份 `THIRD-PARTY-NOTICES.txt`（移除已除役 Whisper、保留 `Silero VAD`）與過時文件／自我完備測試向量。 |
| **P3 硬化＋全系列像素動畫特寫運鏡** | `146` | `1.5.67` | 納入校正精靈旋轉狀態保存、`EncryptedUserDb` `auto` 遇 `external` 雙向升級保護（附可執行 `CASE` 測試）、`DevTouchLabContract` JSON 深度上限／`\uXXXX` 防護／逐行隔離與 `50,000` 行寫入上限、`ManifestUpdater` 強制 `SHA-512 + BLAKE3-512` 雙雜湊驗簽（同步後台自動帶入與驗證阻擋）；後台補齊 `DELETE /api/admin/ios-wishlist/:id` 與 `bulk-upsert` 預設保留既有 `group_tag`/`sort_order`；全系列像素動畫（`safe-v1 v1.1.0` 40 款與後台目錄 52 款）依畫面內容與移動方向配置 4 種特寫運鏡（上→下／下→上／左→右／右→左→全景定格）。 |
| **離線語音雙引擎大升級（X-ASR + Qwen3-ASR）** | `147` | `1.5.68` | 保留 Prefs schema 30 雙槽位 ID（`1` / `3`）零破壞升級離線語音：中階預設改為 Apache-2.0 **`X-ASR 中英主力 (~168 MB)`**（Zipformer-Transducer 內建自動標點與大小寫、零幻覺、80-dim fbank、4 檔 SHA-512 釘死）；旗艦多語改為 Apache-2.0 **`Qwen3-ASR 旗艦多語 (~941 MB)`**（`OfflineQwen3AsrModelConfig`、128-dim fbank、中英混說＋台語／粵語／多語、6 檔含 `tokenizer/*` SHA-512 釘死＋`sanitizeWhisperText` 防幻覺）；全程維持 `convertVoiceOutput` OpenCC 自動轉台灣繁體；自動回收舊目錄 `zipformer-ctc-zh-2025` / `firered-asr2-ctc-zh-en`；補齊 `VoiceModelDownloader` 巢狀子目錄安全回滾與 `ZeroPiiDebugSection` 相對路徑雙雜湊稽核，並同步 3 份授權檔與官網。 |
| **候選字「方案 A」回饋＋核心套件全面升級** | `148` | `1.5.69` | **候選字回饋升級（方案 A）**：於 `CandidateBarView` 繞過 `HorizontalScrollView` 100ms 延遲，實作 `ACTION_DOWN` 0 延遲按壓變色（含 26 主題 WCAG AA 驗證與 `confirmFirstCard` 按壓深化）＋微縮 `0.96x`（超過 `touchSlop` 自動取消不誤閃）；`ACTION_UP` 0 延遲上字換詞，同時於 `imeWindowRoot.overlay` 播 `120 ms` 亮閃微上浮 `5 dp` 淡出鬼影（固定局部 dirty rect 不觸發全鍵盤重繪、工具列／候選列收合與漂浮模式皆不裁切、限額 4 顆並於 `applyTheme`/`onFinishInputView`/`onDetachedFromWindow` 清空）。**核心套件與詞庫全升**：`McBopomofo be42b29`、`OpenCC 85cd9bb`（重編 `data.txt` / `.ocd2` / `.fkdict`）、`BLAKE3 1.8.9`、`libsodium 1.0.23`、`liboqs 0.17.0 mldsa-native`（`-fvisibility=hidden` + `sodium_memzero` DSE 清零）、`Gradle 9.9.4`、`wrangler 4.177.0` 並同步 3 份授權書。 |
| **抗量子雙簽推播開通＋像素預設不循環** | `149` | `1.5.70` | **正式釘選離線根公鑰**：於 `ManifestUpdater.kt` 寫入本機離線產生的 `Ed25519 + NIST ML-DSA-65` 正式公鑰（私鑰永存本機離線目錄，絕不進 Git），並提供 `Sign_Manifest_OneClick.bat` 一鍵雙簽工具；**像素動畫預設改為不循環**：`kw-pixel-v1.schema.json`、`PixelPackParser.kt`、工作室、`safe-v1 v1.2.0`（40 款）與雲端 D1（52 款）全數對齊 `loop = false`；**後台修復與重設**：修復工作室 `build-pack` 漏帶 `license` 導致退回 `1.0.0` 後備圖、D1 補齊全部 52 款 `camera` 運鏡、重設 Manifest 分頁三步驟視覺版面與即時草稿防呆。 |
| **台灣注音譯音字頻校正與常用詞補強** | `150` | `1.5.71` | 新增可重播純 MIT 詞庫校正清單 [tw_builtin_overrides.json](../lexicon-pipeline/tw_builtin_overrides.json) 與 [apply_builtin_overrides.py](../lexicon-pipeline/apply_builtin_overrides.py)：調整 `ㄙㄚˋ` 字頻讓常用譯音字 **`薩`（`-4.72`）** 優先於罕見 `卅`（`-4.754`，保留為第 2 候選），並補齊 `阿薩斯`、`薩爾達`、`巫妖王`、`吉伊卡哇`（維持 `data.txt` 嚴格 UTF-8 鍵值排序 `bad_key_order=0`）。 |
| **候選字確認鬼影淡出放慢至 220 ms** | `151` | `1.5.72` | 依封測手感調整 [CandidateBarView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/CandidateBarView.kt) `GHOST_DURATION_MS` 由 `120L` 放慢至 **`220L`**（亮閃約 `48 ms` ＋ 平滑上浮 `5 dp` 淡出約 `172 ms`），視覺確認更柔和明顯且維持零延遲上字。 |
| **像素預設改為播完停 1 秒自動關閉** | `152` | `1.5.73` | 將預設 `pixelBoardDurationMs` 由常駐 `-1` 改為 `PIXEL_BOARD_DURATION_PACK_DEFAULT (0)`（`Prefs schema 31` 自動遷移舊預設 `-1 → 0`，並保留手動設回常駐選項），[PixelKeycapRenderer.kt](../android-app/pixel-board/src/main/java/com/keyboardwander/pixelboard/PixelKeycapRenderer.kt) 新增 `computeAutoCloseDurationMs` 完整播畢所有影格與運鏡後定格 **1 秒** 自動 CRT 收束關閉。 |
| **安全像素預設開啟＋開關與推播分離** | `153` | `1.5.74` | `Prefs schema 32` 將 `pixelBoardEnabled` 預設改為 `true`（一般使用者固定僅載入內建 40 款安全圖包，舊版 `schema < 32` 平滑遷移），新增獨立 `pixelBoardPushEnabled`（預設 `false`）；兩項開關、時長滑桿與 JSON 匯入維持隱藏於開發者模式，關鍵字觸發加入隨機機率閘門（`1/6`）。 |
| **像素動畫觸發機率調為獨立 25%** | `154` | `1.5.75` | 將 `PixelBoardLimits.TRIGGER_PROBABILITY_DENOMINATOR` 調整為 `4`（每次命中關鍵字獨立 `25%` 機率觸發，非固定計數器）。 |
| **雙軸深度審查硬化＋新增「熱心協力者」徽章** | `155` | `1.5.76` | 修復 `v1.5.72..v1.5.75` 雙軸 Code Review 全數硬問題：`PixelBoardController` 合併 `pendingReloadState` 單一 `AtomicInteger` 並在離開開發者模式時同步清掉自訂圖包快照且於 `matchCommitted(..., allowCustomPack)` 強制把關，根治自訂圖包短暫洩漏；`PixelBoardSettingsSection` 加入 `pushSessionEpoch` 與 `writeCustomPackAtomic(..., shouldCommit)` 消除關閉推播寫檔競態，點「隱藏開發者模式並關閉推播」同步恢復 `pixelBoardEnabled = true` 避免卡死關閉；`PixelKeycapRenderer` 於自動關閉停留 1 秒期間強制末幀／鏡頭定格（即使 `loop = true`）並修正註解錯位；內建 `safe-v1 v1.3.0` 擴充至 **41 款**，新增 100% 原創雙寬度榮譽徽章「熱心協力者」（`helpful_ally`，關鍵字 `亞修連`，左→右特寫運鏡→全景定格）；補齊 `PixelBoardController` 實例單測並同步 `AGENTS.md`／`docs/04`／`docs/05`／`web-site`（`220 ms`）／`manifest.example.json`。 |
| **預設注音詞庫補強「亞修連」雙讀音** | `156` | `1.5.77` | 於 [tw_builtin_overrides.json](../lexicon-pipeline/tw_builtin_overrides.json) 與 `data.txt` 新增 **`亞修連`**（`ㄧㄚˋ-ㄒㄧㄡ-ㄌㄧㄢˊ` 與標準三聲 `ㄧㄚˇ-ㄒㄧㄡ-ㄌㄧㄢˊ`，`-5.50`），維持嚴格 UTF-8 鍵序 `bad_key_order = 0`，輸入 `ㄧㄚˋ ㄒㄧㄡ ㄌㄧㄢˊ` 直接 #1 候選並連動 25% 機率「熱心協力者」徽章動畫。 |
| **9 國亞洲語系離線鍵盤＋Mozc 日文詞庫＋安全點陣 9 語關鍵字** | `157` | `1.5.78` | 合併 `feat/asian-multilingual-stage1`（M0–M3）並開啟 `kw.multilingual=true`（預設 0 勾選零干擾）：新增零依賴純 Kotlin `:multilingual` 模組（日文羅馬字／韓文 2-Set／越南文 Telex／泰文 Kedmanee／印尼馬來／菲律賓／緬甸 Unicode／高棉 NiDA／寮文）、R2 雙簽 BSD-3-Clause Google `Mozc` `FKDICT01 kind=7`（`ja_mozc_v1.fkdict` `v2026123001`，依 `cost` 排序前綴補全）、M2+M3 雙軸 Code Review 修補（`26cc91f`：背景 `close()`、`markClosing()` 防洩漏、懶掛載、UTF-8 嚴格校驗、`storeLock`、L1 隔離、`AlertDialog` 移除確認），以及 `safe-v1 v1.4.0`（+360 組 9 語原生關鍵字）。 |
| **雙軸審查修補：日文 `mmap` 熱卸載、去重重構與授權同步** | `158` | `1.5.79` | 完整落地 `v1.5.77..v1.5.78` 雙軸 Code Review 修補（`0ce12df`，`373 / 373 PASS`）：修復 `ExtModeBridge` 於非日文模式移除日文詞庫後未立即卸載舊 `mmap` 的熱重載缺陷、抽出 `ExtModeBridge.clearComposing()` 統一走 `CommitSink`、以 `ExtLayoutRequest` ＋ `ExtLayoutHelpers.fourRowDirect()` 重構 9 國版面、合併 `ManifestUpdater` 限額串流雙雜湊下載器；同步補齊 `web-site/terms.html` Google Mozc 完整授權聲明、`admin-console` `lang_pack (kind=7)` 清單格式與權威文件。 |
| **M4 亞歐 15 國離線鍵盤＋5 語快選膠囊＋雙軸審查修復** | `159` | `1.5.80` | 落地 M4 亞洲 9 國在地手感升級（12 版面：日文有界 DP 長句漢字轉換＋12 鍵五十音四向滑動、韓文 2-Set 上滑緊音＋Samsung 天地人 10 鍵、越南文 Telex 自動還原＋VNI、緬／高棉／寮智慧重排）與歐洲 6 國零組字原生版面（西／法 AZERTY／德 QWERTZ／葡／義／俄 33 字母 ЙЦУКЕН，合計 **15 國 · 18 版面**，預設全關）；重構左下切換鍵動態顯示 `目前/下一個`、獨立分離 **繁中／簡中** 與長按滑選最多 5 語快選膠囊（`Prefs schema 34`），「帶我去」新增多國語言直達；整合 Thread `702af0cd` P1–P3 修復（`ExtModeBridge` FIFO 競態、`admin-console` `safety_tier` 白名單、`onFuseTripped` 記錄狀態）與 `v1.5.80` 雙軸 Code Review 全數修復（反轉 HUD 文字 WCAG 對比、快選膠囊窄幅縮放與命中帶防重疊、`KoreanCheonjiinComposer` Case 5、`MyanmarUnicodeComposer` 連續前置韻母、`LaoStandardComposer` Nikhahit 順序、`applyCurrentTheme` / 過期 `activeExtLangId`、TalkBack 與 `KwFeatureFlags` 對齊、後台 `lang_pack` `size_bytes` 驗證）。 |
| **19 國 App 介面＋日文 12 鍵 `[123]` 修正＋8 語系商店頁** | `160` | `1.5.81` | 整合 `00e405b`、`4bef1ec` 與 `58b73da`：App 介面擴充至 **19 國語言**（`Prefs schema 35`，自動跟隨系統語言並內建 18 份 `app_*.json`，各 724 keys）、原子 `@Volatile State` `AppI18n`（非阻塞背景初始化、`onTrimMemory` 釋放快取、失敗重試）、語言選擇器 WCAG AA 高對比與 `flushPendingPrefsSave` 防競態重建；修復日文 12 鍵 `[123]` 跨鍵滑動配置（Row 4 Col 1）並補齊全 24 版面回歸測試；同步官網 19 語系與右下浮動地球 FAB、64 張 8 語系商店宣傳圖（`zh-tw / zh-cn / en / ja / ko / vi / th / fr`）與 `docs/04` 8 語系商店文案（台灣保留「注音輸入法」、他國僅「輸入法 / Keyboard」）。 |
| **全 App 19 語系深度補翻（1,983 鍵）＋雙軸審查修補** | `161` | `1.5.82` | 整合 `8aed4a2`：完成 `:ipc-contract`、`:app-settings`、`:ime`、`:offline_ai` 公開介面全面多語接線（18 份 `app_*.json` 由 `724` → **`1,983` 鍵**，`+1,259` 鍵），含口說標點、`VoiceModelDownloader.Pack`、`OverlayPackStore`、`EncryptedUserDb`、金融裝甲類別、外部詞庫格式名、手寫／翻譯／語音服務通知與錯誤訊息；新增 `refreshImeLocalizedUiIfNeeded()` 即時同步 15 個 IME 面板與 `PerfHudView`，修復 `KeyboardCanvasView` 空白鍵圖示判斷（改用 `KeyAction.SPACE`）與 `OfflineVoiceService` 通知頻道冷啟動語系順序；升級 `verify_app_i18n.py`（字串串接防護、48/48 `matchText` 錨點、未本地化目錄屬性與零硬編碼漢字稽核）；通過 `SettingsFeedbackGuard` Toast 導流、`413 / 413` 單測與雙版本 Gate 4。 |
| **深度審查確認項修補（多語膠囊・VNI 還原・記憶體釋放・穩定性硬化）** | `162` | `1.5.83` | 整合 `3c0bd44`：修復 IME 長按 5 語快選膠囊改用在地化 `ext.cap.*` 標籤並於 `verify_app_i18n.py` 補攔 `quickCapsuleLabelOf`；`AppI18n` 補齊 `requestedEffectiveSlug` 與 `failedSlugs` 負向快取消除 `SettingsActivity` 異常重建迴圈；`VietnameseVniComposer` 補齊音系自動還原（`covid19`／`room101`，並保留 `moóc`／`boòng`）；高棉／緬甸語收到母音或記號時自動清除懸空 `្`／`္` 防 `◌`；`JapaneseRomajiComposer` 修正多假名退格後羅馬字候選；`ManifestUpdater` 缺授權不再偽造 `BSD-3-Clause`；`ExtModeBridge` 於 `onTrimMemory` 卸載日文漢字 `mmap` 並支援懶重掛載；通過 `417 / 417` JVM 單測。 |
| **全 App 四維深度審查總修復（IME 視窗安全・IPC 非同步化・無障礙・滑打/手寫體驗硬化）** | `163` | `1.5.84` | 完成全 App（架構／程序／安全／體驗）兩輪深度審查與零殘留覆核：① **安全**：`:ime` 主視窗全面實裝 `filterTouchesWhenObscured`、`setHideOverlayWindows(true)`、`ACCESSIBILITY_DATA_SENSITIVE_YES` 與敏感／裝甲／隱身／剪貼簿動態 `FLAG_SECURE`；`SettingsFeedbackGuard.showManagedDialog()` 與備份密碼／清詞頻對話框全面加上 `FLAG_SECURE` 並即清輸入緩衝；`ACTION_SCREEN_OFF` 徹底清除 `PinnedClipboardStore`/`EmailHistoryStore` 解密快取與 `:ime` 記憶體明文／`pendingBoosts`／`engine` boosts；`PinnedClipboardStore`/`EmailHistoryStore` 改採奈秒 `Files.readAttributes` 印記、StrongBox/API 35 金鑰與 fail-closed 防清庫；`VoiceModelDownloader`/`ManifestUpdater` 強化重導向主機與路徑白名單；`OfflineRerankService` 補 `assertSameUid()`、`pcm_wipe.cpp` 消除 strict-aliasing UB、`keyboard_wander_jni.cpp` 補 NUL 拒收與 `ExceptionCheck`、C++ `fkdict` 強化整數溢位邊界、Gate 4A/4C1/4C2 擴大稽核覆蓋；② **程序**：`IHandwritingService`/`ITranslateService`/`IVoiceService` 無回傳 IPC 改 `oneway`，補齊 `bindGeneration`+`linkToDeath`、語音急停獨立 `controlExecutor` 消除隊頭阻塞、`OfflineVoiceService` 修正備援 FGS 與跳板 `AtomicBoolean` 驗證／`stopSelf(lastStartId)`、`SettingsDownloadCoordinator.detach()` 清佇列、`KeyboardWanderApplication.onTrimMemory` 跨 3 行程釋放 `AppI18n` 快取（延遲載入 `fallbackEnMap`）；③ **體驗與無障礙**：`KeyboardCanvasView` 實裝零依賴 TalkBack `AccessibilityNodeProvider`（含佈局重建同步與 `kb.key.globe_cd`）、`KeyboardWanderToggleSwitch` 補齊 Switch 語意與 OFF 態描述、修正英文滑打撞上下滑手勢衝突、無縫打通手寫＋即時離線翻譯與退出全螢幕手寫還原單手／浮動模式、5 語快選膠囊延遲頂部列免畫面跳動、歐語版面 WYSIWYG 角標一致、4 處元件補齊 WCAG AA 對比與非 CJK 文字 `ellipsize`、剪貼簿操作鈕加大至 `32×32dp`；通過全 5 模組單測、`verify_app_i18n.py`（1,986 鍵）、`verify_repo_hygiene.py` 與雙版本 Gate 4。 |
| **修復設定頁「帶我去」跳轉後誤彈半透明預覽鍵盤** | `164` | `1.5.85` | 根治設定頁使用「帶我去」跳進進階頁捲動時 `AbsSeekBar` `ACTION_CANCEL` 觸發 `onStopTrackingTouch()` 進而由 `預覽疊層透明度` 滑桿靜默開啟 72% 半透明 `KeyboardPreviewOverlayView` 之缺陷：`addHairlineSliderRow` 補 `hasUserProgressDelta` 保護杜絕捲動取消誤提交；預覽開關關閉時隱藏透明度滑桿且移除自動反推開啟；開啟「帶我去」或切換離開「進階」分頁時自動關閉預覽疊層；`KeyboardPreviewOverlayView` 右上角新增一鍵 `[✕]` 關閉鈕（其餘區域維持 100% 穿透）。 |
| **全 App 19 語系語義稽核總修補（轉義・誤譯・過期文案・術語統一）** | `165` | `1.5.86` | 完成全 App 19 語系 × 1,986 鍵（37,734 條字串）深度語義稽核與修復：① **腳本護欄**：修正 `verify_app_i18n.py` `unescape_kt()` 單遍解轉義（根治 `ai.vp.output_hint` 9 語包 `\\\n` 雙重轉義斷行）並新增 `\\\n`／`零隐私`／過期文案檢查；② **P0/P1 修復**：更新過期 `adv.cat.offline_ai.sub`（2 款語音）、`voice.err.oom_flagship`（`X-ASR`）、`guide.c6.desc`（`10 色膠囊`）、`sponsor.thanks_ok`（「關閉」）、`basic.c6.title`（10 國互譯）、`lang.group_asia`（9 組 · 10 語）、10 語 `theme.name.espresso_leather`（深焙胡桃/Walnut）；修復 `zh-cn` 11 處 `零隐私` → `零个人数据`、`es`/`ja`/`ko` `touch.slider.*` 語義反轉、`vi` `ai.voice.trust_body` 隱私邊界反轉與 `tắt Zhuyin`、`th` `เข้มงวด` → `เชิงรุก`、`my` `basic.wiz.s3_todo`、`ms` `Renyah` → `Tajam`、`fil` `pahalang` → `pahilis` 與未翻英文 UI／語系名、`lo` `ຍົກເລີກ`/`ບໍ່ໄດ້ຕິດຕັ້ງ`/`Deep Teal`/`ຈຸດ` 撞名、`ru` `Отмена` → `Вернуть` 與 `touch.pair.up` 撞名、`fr` `Relancer`/`initialiser`/`Clips`；③ **P2/P3 統一**：統一預設海鹽薄荷／深海靜青命名、`de` → `Sie`、`pt` → `PT-BR`、`km` Coeng `្ដ`、`zh-tw` 宣告式／長按／筆畫／拖柄／免版稅與 `zh-cn`/`ja`/`ko`/`es`/`fr`/`de`/`ms`/`id`/`my`/`km`/`lo`/`en` 細節潤飾。 |
| **隱藏注音底排句號鍵（預設開）＋空白列偏置修正＋安全／下載硬化** | **`166`** | **`1.5.87`** | 整合客服 #18 回饋與雙批系統硬化及審查修補：① **注音底排精簡（`Prefs schema 36`）**：新增 `hideZhuyinPeriodKey`（預設 `true`，含設定頁開關與即時預覽），隱藏 4 套注音版面底排 `[。]` 並加寬置中空白鍵（大千 `3.26f` / 含地球 `2.56f`），同步將 `[，]` 右下與下滑改為快速 `。`（`KeySpec.alwaysAllowFastFlickDown` 獨立於 `flickDownSymbols`），關閉即恢復 `[。]`（長按手寫）與麥克風下滑；② **觸控命中修正**：`KeyHitResolver.effectiveX` 於空白列保留使用者顯式水平補償 `userDx`，僅衰減 `visualAnchorDxPx` 與垂直 `dy`；③ **安全、下載與可靠性硬化**：`VoiceModelDownloadService`（`FOREGROUND_SERVICE_DATA_SYNC`，嚴格限於 `:app-settings` 主進程）新增前台退回／逾時提示（`voice.dl.status_fg_only`，18 包 **`1,995` 鍵**）、`EncryptedVaultSection` 關閉密碼對話框自動清理 0-byte SAF 備份檔、`KeyboardWanderImeService` 於 `appendToTranslateSource` 保留超長貼上前綴並於鎖屏競態顯式清除 `userBoosts`/`userPhrases`、`HandwritingPadView` 快取全螢幕徽章省略與提示文字大小；同步官網 19 語系與 `docs/04` 21 組更新日誌。 |
| **剪貼簿快速貼上小卡補發＋欄位型裝甲暫停解除＋Email 判定加強** | `167` | `1.5.88` | 修復使用者回報「在別的 App 複製文字後，頂部工具列有時不顯示快速貼上小卡」（多發於複製 Email）：① **`ArmoredClipboardManager` 小卡補發機制**：`pollOnInputStart()` 命中相同指紋時改呼叫 `rearmQuickPill()`，以純函式 `resolveRearmTtlMs()` 決策——開鍵盤時若該則仍在歷史 TTL 內且未被貼過（`consumedFingerprint`）即重新補發 120 秒小卡（上限為歷史剩餘 TTL），重新複製相同文字（含 60 秒 OTP）一律補發；根治「小卡 120 秒自複製當下起算、`:ime` 程序被系統回收與否結果不一致」的根因；② **欄位型裝甲暫停隨鍵盤收起解除**：`onFinishInputView` 改為 `setArmorPaused(manualIncognito || !isUserUnlockedSafe() || isDeviceLockedSafe())`，避免離開密碼／金融欄位後在其他 App 複製的內容被 `recordSuppressedCurrentClip()` 永久標記為敏感（無痕／鎖屏／BFU 暫停與敏感欄位開啟期間的抑制完全不變）；③ **Email 判定加強**：密碼啟發式改採 `looksLikeEmailAddress()` 寬鬆包含判定，`mailto:`／`<>` 包裹的 Email 不再被誤殺，三個啟發式移入 `companion object` 供單測；新增 `ArmoredClipboardHeuristicsTest`（email 七形狀不過濾、六類機密仍過濾、補發決策表），`:ime` **`134 / 134 PASS`**；同步 `docs/04` 21 組更新日誌、`manifest.example.json` 與官網版本字串。 |
| **新增 TinyASR 輕量離線多語語音引擎（平行並存，零 R2）＋雙軸審查修補** | **`168`** | **`1.5.89`** | 在完全不動既有 `X-ASR` / `Qwen3-ASR` / Google 系統語音核心的前提下，以平行引擎槽位 **`VOICE_TINYASR = 5`**（沿用 `Prefs schema 36` 與 `IVoiceService` v5）整合純 Rust 零外部相依 **`dkaraush/tinyasr`**（`82df8aa`，Apache-2.0；`arm64-v8a` stripped `.so` 僅 `0.88 MiB`）與 12 個 `.tzf.gz` 語言包＋共用 `silero_vad.onnx.gz` v6（覆蓋 **18/19 語系與粵語**，排除 `fil` 與台語）：① **零 R2 供應鏈**：鎖定 HuggingFace 不可變 Commit SHA `688bb321efd4609a4ff1378647faba0a6ce4e48e` 直載，逐檔於 `TinyAsrCatalog` 釘死精確位元組數＋`SHA-512`＋`BLAKE3-512`（經 13 檔 `HEAD Content-Length` 實測核對），防 Zip Bomb 有界解壓；② **物理隔離與 PCM 零殘留**：僅編入 `:offline_ai`（Gate 4C2 禁 `dlopen`，僅核准 Rust `panic_abort` 之單一 `dlsym@LIBC`），`session.rs`／`file.rs`／`model.rs` 補齊 `Drop` 與全暫存緩衝 `write_volatile` 覆零；③ **雙軸 Code Review 修補**：`prewarm()` 與 `startSession()` 嚴格單槽 RAM 互斥釋放 `tinyAsrStore`、`getStatusJson()` 切換 TinyASR 效能欄位、`VoiceSessionController.onError()` 移除 UI 執行緒磁碟 I/O、`VoiceModelDownloader.downloadStartGuard` 根治下載器 TOCTOU 競態、刪除模型與磁碟檢核移至 `ioExecutor`、進度條對齊含共用 VAD 總容量、補齊 `THIRD_PARTY_LICENSES.md` `model.rs`／3 份 `THIRD-PARTY-NOTICES.txt` 與 Gradle `tinyasr.h` 輸入；通過 Rust `44/44 + 2`、5 模組 JVM 單測、衛生／18 語 2,032 鍵檢查與 Debug/Release 雙版本 Gate 4。 |
| **十字架快捷預設調整（`schema 37`）＋3 步啟用完才跳引導＋常駐醒目「新手引導」卡片** | `169` | `1.5.90` | ① **八向十字快捷預設調整（`Prefs schema 37`）**：`QuickFlickCatalog` 改為 `↖ 隱身` / `↗ 翻譯` / `→ 手寫` / `↓ 剪貼`（其餘 `←` 設定、`↑` 語音、`↘` 尺寸、`↙` 停用不變），同步 18 份 `app_*.json` 語系包；`schema < 37` 僅在 4 槽仍為舊預設時單次遷移，完整保留任何自訂方向；② **自動引導觸發條件修正**：`SettingsActivity` 改為 `wizardStep1Ok && wizardStep2Ok && wizardStep3Ok`（啟用＋預設鍵盤＋麥克風權限三步全部完成）才自動彈出 4 步驟問答精靈，提前手動開啟不吃掉首次自動觸發；③ **常駐醒目入口**：於 `OnboardingCardWizardOverlay.kt` 抽出共用 `buildOnboardingGuideBanner(...)`，同時置頂常駐於「基本」（快速啟用卡正下方）與「進階」最上方，永不隱藏（略過或 `3/3` 完成皆可一鍵重開）。 |
| **語音切換一屏精簡＋設定頁四階卡片化與 TinyASR 可收合分組＋TTFT 修正＋雙軸審查修補** | `170` | `1.5.91` | ① **鍵盤內一屏免滾動切換**：`VoiceEngineSwitchPanelView` 精簡為單行「階級＋大小」（`輕量（極速）→ 中階（平衡）→ 高階（識別度高）→ Google 線上語音`），220dp 最低高度亦可一次看全免滾動；開啟面板自動隱藏上方殘留候選詞（`syncChromeVisibility`），統一標籤為 `輕量／中階／高階／Google`；② **設定頁 UI/UX 重構**：`OfflineAiModelsSection` 整併原本重複三層狀態列／大按鈕／長單選列為 4 張階梯卡片，**TinyASR 清單預設收合**、點開才顯示並可隨時收合（含下載中收合不強制彈回、於卡片 meta 顯示即時百分比），12 包分為「常用主力／亞洲語系／歐洲語系」並標註 `搭配鍵盤`；「基本」分頁同步新增 `輕量（極速）TinyASR` 列與獨立「語系」跳轉鈕，並補齊與 `TinyAsrPackDownloader` 並發下載鎖；③ **執行期與雙軸審查硬化**：`OfflineAiModelsSection` 消除 UI 執行緒重複磁碟／PackageManager IPC、修補非 CJK 語系名擠壓 `kbChip` 與 `isCancelling()` 取消態並快取 `prefRenderers` 防無謂重建；`OfflineVoiceService` 修正 TinyASR `ttft_ms` 改自開口偵測起算、重設新會話指標並補齊 `<320ms` 尾段 RTF 計算；`ZeroPiiDebugSection` 補 `tinyasr_installed`／`tinyasr_pack_count`；同步更新 18 份 App 語系包與 19 語系官網三階表與「切鍵盤自動換包」規則說明。 |
| **按鍵預設間隙調整為左右 `5 dp`／上下 `6 dp`（`schema 38`）** | `171` | `1.5.92` | 依手感調整將 `KeyboardWanderPrefs` 預設 `DEFAULT_KEY_GAP_DP` 由 `3 → 5 dp`、`DEFAULT_ROW_GAP_DP` 由 `5 → 6 dp`（`CURRENT_SCHEMA_VERSION = 38`）；`schema < 38` 且仍停留在舊預設 `(3, 5)` 時自動單次遷移，保留自訂值與 `schema >= 38` 顯式設回 `(3, 5)` 之選擇；同步更新 `ErgonomicsAndGesturesSection`、18 份 `app_*.json`（2,035 鍵）與 `KeyboardWanderIpcUnitTest`（補 3 組遷移與保留斷言）。 |
| **設定頁自動依序排隊下載（解鎖其他下載鈕）** | `172` | `1.5.93` | 下載進行中不再鎖住其他未安裝模型下載按鈕：① **統一語音跨引擎 FIFO 佇列**（新增 `VoiceDownloadQueue.kt`）：同時協調 `X-ASR`、`Qwen3-ASR` 與 12 個 `TinyASR` 語言包，下載中點其他未安裝包直接排隊（免重複彈窗），完成／失敗／取消後自動 `pumpNext()`（含背景續跑），點 `排隊中 #N` 可單獨移出佇列；已安裝項目刪除鈕維持下載期保護；② **離線翻譯 10 語佇列解鎖**：`SettingsDownloadCoordinator.startTranslateBatchDownload` 支援下載中直接追加至 `pendingQueue`（自動去重）並新增 `removeQueuedTranslateLanguage()`；③ 同步 `OfflineAiModelsSection`、`BasicSettingsSection`、`SettingsActivity`、`AdvancedSettingsSection` 與 18 份 `app_*.json`（新增 4 個佇列鍵，共 `2,039` 鍵），補齊 `VoiceDownloadQueueStateTest` 與翻譯追加／移除單測。 |
| **內建安全像素圖包新增「樂咖小白馬」（`safe-v1 v1.5.0` · 42 款）** | **`173`** | **`1.5.94`** | 內建安全像素白板圖包 `safe-v1` 升級至 **`v1.5.0`（42 款）**，新增原創手繪像素角色 `loka_white_horse`（「樂咖小白馬（手繪跨步）」，奶油白漫畫風 `48×74`、6 幀微動畫、3 關鍵幀由上而下特寫運鏡），同步配置 16 組多語系關鍵字（繁中 `小馬`／`樂咖馬`／`小白馬`、簡中 `小马`／`小白马`、英 `pony`／`white horse`、日 `ポニー`、韓 `백마`、越／泰／印馬／菲／緬／高棉／寮共 12 語）並與 `running_pony` 完整去重；同步更新 `PixelBoardCoreTest`、`PixelBoardSettingsSection`、`admin-console` 與 `docs/04` 21 語更新說明。 |
| **VAD 前滾動與CTC修正** | `72` | `1.4.15` | 恢復 `300 ms` pre-roll、移除 CTC 重複裁切並加速 Silero VAD 起音偵測（`5fed1c2`）。 |
| **快取解耦與效能優化** | `73` | `1.4.16` | 快取已解鎖 DB／KeyStore／IPC 控制碼、解耦執行緒池、修復 `KeyFeedbackPlayer` 與 CTC 標點同音字（`cd4f0b1`）。 |
| **VAD/ORT 執行緒調優** | `74` | `1.4.17` | 移除永久預覽黑名單、收緊 VAD 切塊、動態縮放 ORT 執行緒並將 `VoiceBarView` 限幀至 `30 FPS`（`df6d297`）。 |
| **串流即時離線語音** | `75`–`76` | `1.4.18`–`1.4.19` | 新增第 4 套離線語音包 **`Streaming Zipformer-zh-14M`**（~25 MB，Apache-2.0，`VOICE_STREAMING_ZH = 5`），並於開啟語音時主動推薦下載（`3f1ceda`、`015eccd`）。 |
| **10 組膠囊色＋8 向偵測** | `77` | `1.4.20` | 擴充為 10 組配對收音膠囊配色（預設海鹽薄荷 `5`）並新增 8 方向縫隙邊界偵測 [KeyHitResolver.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyHitResolver.kt) `keyGapBoundarySensing`（`e793a06`）。 |
| **首字防截斷** | `78` | `1.4.21` | 消除離線語音首字截斷並加快串流即時起音輸出（`2f674a6`）。 |
| **Phase 1–3D 升版** | `79` | `1.5.0` | 完成 Phase 1–3D 系統強化、Review 修復、22 佈景 WCAG AA 對比稽核與網站同步後升版（`9845c3f`）。 |
| **第一輪審查修復** | `80` | `1.5.1` | 恢復 `AudioRecord` 1 秒緩衝、硬化 `protect_top1` 防重排／防覆寫不變量與修正註解文案（`acfa1be`）。 |
| **Track R 修復** | `81` | `1.5.2` | 防止 Track R 聲母顛倒搶走無聲調多音節詞（`831c7cd`）。 |
| **現行封測基線（個人自造詞庫＆外部匯入）** | **`82`** | **`1.5.3`** | ABI v7 個人自造詞庫（10,000 筆、參與整句選字）、SQLCipher v3 與純文字外部詞庫自動偵測匯入（`kw-dict-v1` CSV/TSV/JSON、新酷音、自然、小麥、微軟、Rime、Gboard、Apple plist）、窄範圍 Track R 空白鍵修正與 M1–M4 / M4c 審查硬化。 |

### 1.6 Release 簽章 Keystore 規格與 AAB 打包參數

* **Upload Keystore 規格**（見 [04-Google-Play-Store-Listing.md](./04-Google-Play-Store-Listing.md)）：`RSA 4096` 位元、效期 `10000` 天、別名 `keyboardwander_upload`、預設本機檔路徑 `C:\Users\Luke\Documents\KeyboardWander-Release\keyboardwander-upload.jks`。
* **憑證注入方式**：`app/build.gradle.kts` 僅讀取環境變數或未納入 Git 的 `android-app/local.properties`（**嚴禁寫入或外洩真實密碼**）：
  * `KEYBOARDWANDER_KEYSTORE_PATH`
  * `KEYBOARDWANDER_KEYSTORE_PASSWORD`
  * `KEYBOARDWANDER_KEY_ALIAS`
  * `KEYBOARDWANDER_KEY_PASSWORD`
* **Release Build 與 Bundle 參數**：`isMinifyEnabled = true`、`isShrinkResources = true`、`isDebuggable = false`、`bundle.abi.enableSplit = true`、`bundle.density.enableSplit = true`、`bundle.language.enableSplit = false`。

---

## 第二章：系統架構、跨行程契約與變現／內購（加購）規格

### 2.1 三行程物理隔離拓撲

Android 端嚴格拆分為 **3 個 OS 行程**，確保 `:ime` 鍵盤二進位本體永遠與網路、廣告、內購及重型 AI 引擎物理分離：

```mermaid
flowchart TD
    subgraph P_IME[":ime 獨立行程 (directBootAware=true, 物理零聯網)"]
        IME_UI["KeyboardWanderImeService / 原生 View + Canvas"]
        CORE_FFI[":core-ffi JNI (NativeCoreEngine + NativeCrypto)"]
        IME_UI --> CORE_FFI
    end

    subgraph P_AI[":offline_ai 獨立行程 (directBootAware=false, exported=false)"]
        V_SVC["OfflineVoiceService + GoogleSystemSpeechBridge"]
        HW_SVC["OfflineHandwritingService (ML Kit Digital Ink)"]
        TX_SVC["OfflineTranslateService (ML Kit Translate)"]
        WM["WorkManager (MlKit 19.0 + Work 2.12.0, Clearcut 已移除)"]
    end

    subgraph P_MAIN["主行程 (com.keyboardwander.ime)"]
        APP["KeyboardWanderApplication (延遲 Configuration.Provider)"]
        SET["SettingsActivity (四分頁薄殼 / INTERNET / Play Billing 9.2.1)"]
        DL["VoiceModelDownloader + ManifestUpdater (Ed25519 + ML-DSA-65)"]
        SET --> DL
    end

    IPC[":ipc-contract (DE Prefs v15 / CE SQLCipher 4.22.0 / 8 AIDL)"]
    CPP["core-engine (C++20: McBopomofo + PinyinEngine + SymSpell + OpenCC + libsodium + BLAKE3 + liboqs)"]

    CORE_FFI --> CPP
    IME_UI <--> IPC
    SET <--> IPC
    IME_UI <-->|"AIDL IPC (6 介面)"| V_SVC
    IME_UI <-->|"AIDL IPC"| HW_SVC
    IME_UI <-->|"AIDL IPC"| TX_SVC
    SET <-->|"AIDL 管理下載狀態"| HW_SVC
    SET <-->|"AIDL 管理下載狀態"| TX_SVC
    HW_SVC --> WM
```

### 2.2 Gradle 7 模組與核心檔案地圖

| 模組／目錄 | 歸屬行程 | 關鍵檔案清冊與職責 |
| :--- | :--- | :--- |
| **`:app`** | 主行程 | [KeyboardWanderApplication.kt](../android-app/app/src/main/java/com/keyboardwander/app/KeyboardWanderApplication.kt)（延遲 `Configuration.Provider`、debug-only `:ime` `StrictMode`）、[app/build.gradle.kts](../android-app/app/build.gradle.kts)（`stageLexiconAssets`、Gate 4A/4C1/4C2/4C3、排除 16.65 MB `libsherpa-onnx-c/cxx-api.so`）、[app/AndroidManifest.xml](../android-app/app/src/main/AndroidManifest.xml)（移除 3 個 `datatransport`、全釘 `:offline_ai`）、[proguard-rules.pro](../android-app/app/proguard-rules.pro)。 |
| **`:ime`** | `:ime`（`directBootAware="true"`） | `KeyboardWanderImeService`、`KeyboardCanvasView`、`LayoutSpec`、`KeyHitResolver`、`CandidateBarView`、`TopToolbarView`、`VoiceBarView`、`CompactVoiceStripView`、`VoiceEngineSwitchPanelView`、`VoiceModelPromptPanelView`、`VoiceSessionController`、`HandwritingPadView`、`TranslateBarView`、`EmojiKaomojiPanelView`、`ClipboardPanelView`、`KeyboardResizeOverlayView`、`StrokeInputEngine`、`EmailDomainSuggester`、`FinancialArmorRegistry`、`ArmoredClipboardManager`、`FeedbackHelper`、`ImeIcons`、`DiagnosticsRingBuffer`、`PerfHudView`；受 `verifyImeClasspathDebug/Release`（Gate 4B）鎖死。 |
| **`:core-ffi`** | 共用於 `:ime` / `:app-settings` | `NativeCoreEngine`、`NativeCrypto`、`keyboard_wander_jni.cpp`；靜態連結 `core-engine` 產出 `libkeyboard_wander_jni.so`。 |
| **`:ipc-contract`** | 共用契約層 | `KeyboardWanderPrefs`、`VoiceContract`、`VoiceAudioMeter`、`OfflineModelRegistry`、`ThemeCatalog`、`ImeThemePalette`、`TranslateLanguageCatalog`、`QuickFlickCatalog`、`SettingsIntentExtras`、`SystemVoiceImeHelper`、`EncryptedUserDb`、`KeyboardWanderBackupCodec`、`PinnedClipboardStore`、`EmailHistoryStore` 及 6 支 `.aidl`。 |
| **`:offline_ai`** | `:offline_ai`（`exported="false"`） | `OfflineVoiceService`、`OfflineHandwritingService`、`OfflineTranslateService`、`VoiceTrampolineActivity`、`OfflineAiMlKitBootstrap`、`GoogleSystemSpeechBridge`、`PcmAudioCapturer`、`VoiceModelStore`、`NativePcmWipe`（`pcm_wipe.cpp`）。 |
| **`:sherpa-onnx-prebuilt`** | 僅連結至 `:offline_ai` | 封裝 `android-app/offline_ai/libs/sherpa-onnx-2.0.4.aar`。 |
| **`:app-settings`** | 主行程 | `SettingsActivity`、`BasicSettingsSection`、`BasicSettingsProjection`、`AdvancedSettingsSection`、`ThemeGallerySection`、`ErgonomicsAndGesturesSection`、`FlickCustomizerSection`、`OfflineAiModelsSection`、`EncryptedVaultSection`、`ZeroPiiDebugSection`、`ThirdPartyNoticesSection`、`SupportAndSponsorSection`、`SettingsUiStore`、`SettingsDownloadCoordinator`、`SettingsFeedbackGuard`、`VoiceModelDownloader`、`ManifestUpdater`、`VoiceSwitchConfirmStrip`、`GestureGuideDiagrams`、`InputModeCarouselHelper`、`KeyboardPreviewOverlayView`、`PinyinSettingsHelper`。 |
| **`core-engine/`** | 跨平台 C++20 靜態庫 | `keyboard_wander_core.h`、`keyboard_wander_c_api.cpp`、`keyboard_wander_engine.cpp/.hpp`、`pinyin_engine.hpp`、`shorthand_engine.hpp`、`symspell_engine.hpp`、`opencc_bridge.hpp`、`fkdict_reader.hpp`、`mapped_file.hpp`、`scratch_arena.hpp`、`user_db.hpp`、`backup_crypto.cpp`、`pqc_shims/*`。 |

### 2.3 C++ 核心實作真相（藍圖 vs 現行封測差異）

* [MASTER-BLUEPRINT.md](../MASTER-BLUEPRINT.md) 原規劃以 `librime` + `marisa-trie` 處理拼音／雙拼；**現行 Android 封測版實際並未引入 `librime`**，而是以自研零拷貝 `mmap` C++20 [PinyinEngine](../core-engine/src/pinyin_engine.hpp)（讀取由 MIT `McBopomofo` `data.txt` 編譯之 `fk_pinyin.fkdict`）直接提供全拼、4 種雙拼與 11 組模糊音，徹底迴避額外 C++ 依賴膨脹與潛在 GPL 污染。

### 2.4 AIDL 跨行程介面、Deep-Link 常數與儲存分層

#### （1）全部 6 支 AIDL 介面與方法簽名（`android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/`）

| AIDL 檔案 | 方向 | 公開方法 |
| :--- | :--- | :--- |
| `IVoiceService.aidl` | `:ime` → `:offline_ai` | `getProtocolVersion()`、`prewarm(engineMode, vadThresholdX100)`、`startSession(...)`、`interruptCurrentUtterance(nonce)`、`finishSession(nonce)`、`killAudioSession(nonce, reason)`、`getStatusJson()` |
| `IVoiceCallback.aidl` | `:offline_ai` → `:ime` (`oneway`) | `onTranscript(nonce, utteranceId, revisionSeq, phase, engineMode, displayText, ttftMs)`、`onStateChanged(nonce, state)`、`onAudioLevel(nonce, level0To100, speechDetected, silenceRemainingSec)`、`onError(nonce, errorCode, detail)` |
| `IHandwritingService.aidl` | `:ime` / `:app-settings` → `:offline_ai` | `recognize(requestId, xs, ys, ts, strokeLens, preContext, w, h, cb)`、`checkModelReady(cb)`、`downloadModel(cb)`、`deleteModel(cb)`、`releaseModel()` |
| `IHandwritingCallback.aidl` | `:offline_ai` → 呼叫端 (`oneway`) | `onCandidates(requestId, candidates)`、`onModelStatus(downloaded, detail)`、`onError(requestId, errorCode, detail)` |
| `ITranslateService.aidl` | `:ime` / `:app-settings` → `:offline_ai` | `listDownloadedModels(cb)`、`checkPairReady(src, dst, cb)`、`downloadLanguage(lang, cb)`、`deleteLanguage(lang, cb)`、`translate(requestId, src, dst, text, cb)`、`releaseTranslators()` |
| `ITranslateCallback.aidl` | `:offline_ai` → 呼叫端 (`oneway`) | `onTranslated(...)`、`onPairStatus(...)`、`onDownloadedModels(langCodes)`、`onDownloadStatus(...)`、`onError(...)` |

#### （2）Deep-Link Extra 常數（[SettingsIntentExtras.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/SettingsIntentExtras.kt)）

`EXTRA_SCROLL_TO_HANDWRITING` (`scroll_to_handwriting`)、`EXTRA_SCROLL_TO_VOICE` (`scroll_to_voice`)、`EXTRA_SCROLL_TO_TRANSLATE` (`scroll_to_translate`)、`EXTRA_SCROLL_TO_CLIPBOARD` (`scroll_to_clipboard`)、`EXTRA_MISSING_LANGS` (`missing_translate_langs`)。

#### （3）資料儲存分層（DE vs CE vs RAM-only）

| 儲存分層 | 實體路徑／儲存對象 | BFU 未解鎖可讀？ | 安全與並發規範 |
| :--- | :--- | :---: | :--- |
| **Device Encrypted (`DE`)** | `fk_prefs.properties`、`fk_prefs.lock`、`fk_ime_metrics.json`、`fk_open_resize.flag` | ✅ 是 | `FileChannel` 跨行程鎖 + 暫存檔 `fsync` + 原子 `renameTo`；修改一律走 `updateAtomic()`；快取驗證採 `Files.readAttributes` 完整 `FileStamp(fileKey, epochSec, nano, size)`。 |
| **Credential Encrypted (`CE`)** | `fk_user.db`、`fk_user_db.key.enc`、`PinnedClipboardStore`、`EmailHistoryStore`、`filesDir/models/*`、`fk_declarative_hotfix.json` | ❌ 否 | 必先檢查 `UserManager.isUserUnlocked`；`fk_user.db` 金鑰採 AndroidKeyStore `StrongBox` 優先 / `TEE` 回退，僅於 API 35+ 且安全鎖屏開啟 `setUnlockedDeviceRequired(true)`；啟用 `PRAGMA secure_delete = ON` 與 `TRUNCATE` journal。 |
| **Settings 私有 UI 記憶 (`CE`)** | `SharedPreferences("fk_settings_ui")` | ❌ 否 | 僅 `:app-settings` 讀寫 `last_primary_tab`（`0` / `1`）與 `preferred_offline_voice_mode`（`1..3`），絕不污染 `KeyboardWanderPrefs` 或備份。 |
| **RAM-only** | `ArmoredClipboardManager`、語音 PCM 緩衝、備份明文 JSON | — | 剪貼暫存於 `5 / 15 / 30` 分鐘（預設 `15`）自動焚毀並跳過 `EXTRA_IS_SENSITIVE`；語音上屏由 `NativePcmWipe` 原生歸零；全檔停用系統自動備份（`android:allowBackup="false"`）。 |

### 2.5 變現與 Google Play Billing 9.2.1 內購（加購／自願贊助）規格

* **現行已實作內購機制（[SupportAndSponsorSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/SupportAndSponsorSection.kt)）**：
  * **隔離邊界**：僅存在於 `:app-settings` 頂層第 4 分頁 `贊助`，`:ime` 物理零引入 `com.android.billingclient`（Gate 4B/4C1 把關）。
  * **3 個 Google Play 消耗型一次性商品 SKU**（純自願打賞，無任何功能鎖定，App 內嚴禁外部付款連結）：
    1. `keyboardwander_tip_coffee` — 小杯美式（建議 TWD 50）
    2. `keyboardwander_tip_boba` — 台灣珍奶（建議 TWD 120）
    3. `keyboardwander_tip_armor` — 頂級護航（建議 TWD 300）
  * **Billing 9.2.1 實作要點**：
    * 建立 `BillingClient` 時必須設定 `.enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())` 與 `.enableAutoServiceReconnection()`。
    * `queryProductDetailsAsync` 必須讀取 `queryProductDetailsResult.productDetailsList`（Play Billing 8+ 新回傳包裹類型）。
    * 交易完成後自動呼叫 `consumeAsync`，確保可重複打賞且不會因未核銷在 3 天後遭 Play 自動退款；`SettingsActivity` 啟動時即背景連線對帳未結算之 `PENDING` 訂單。
* **Google Play Data Safety 填答基準（見 [04-Google-Play-Store-Listing.md](./04-Google-Play-Store-Listing.md)）**：僅勾選 **「財務資訊 → 購買記錄（Optional — 僅使用者主動點擊贊助結帳時由 Google Play 處理）」**，其餘所有資料類型（位置、個人識別、打字、音訊、聯絡人、裝置 ID）全為「否」，且本 App 無帳號系統。
* **AdMob 現況**：`MASTER-BLUEPRINT.md` 規劃之設定頁底部 `npa=1` 非追蹤橫幅，在**目前 Android 封測版尚未納入任何 Google Mobile Ads SDK**，[web-site/app-ads.txt](../web-site/app-ads.txt) 僅為預留佔位檔。

### 2.6 Cloudflare 零月租維運後台與 Worker API 清冊

後台程式碼位於 [admin-console/src/worker.js](../admin-console/src/worker.js)，D1 結構定義於 [admin-console/schema.sql](../admin-console/schema.sql)（`pack_downloads_daily`、`debug_tickets`、`contact_messages` 三張表，零 IP / 零 Device ID / 零 Keystrokes）：

| 端點 | 權限／限制 | 行為與資料規範 |
| :--- | :--- | :--- |
| `GET /manifest.json` | 公開（Edge 快取 5 分鐘） | 從 R2 `PACKS_BUCKET` 讀取已簽章清單，供 `ManifestUpdater` 拉取。 |
| `GET /packs/*` | 公開（Immutable 快取 1 天） | 從 R2 串流下載模型／詞庫包，並在 D1 `pack_downloads_daily` 以 `(pack_id, version, day_utc)` 執行匿名 `+1`。 |
| `POST /api/contact` | 公開（每 10 分鐘 5 次短效雜湊節流 + Honeypot） | 限制 JSON ≤ 8 KB、訊息 `5..4000` 字，寫入 `contact_messages`。 |
| `POST /api/debug-report` | 公開（≤ 16 KB） | 僅接收 `keyboardwander-zero-pii-v1`，強制剔除未知欄位後寫入 `debug_tickets`。 |
| `GET /api/admin/overview` | `ADMIN_API_TOKEN` 常數時間 SHA-256 驗證 + Admin Origin CORS + Zero Trust | 彙整下載統計前 50 筆、診斷單前 40 筆、聯絡單前 60 筆。 |
| `PATCH /api/admin/contact/:id` / `ticket/:id` | 同上管理員驗證 | 更新回覆狀態與備註（`note ≤ 500` 字）。 |
| `PUT /api/admin/manifest` | 同上管理員驗證 | 檢驗 `<= 512 KB` 且必含 `payload_b64`、`signature_ed25519`、`signature_mldsa65` 後發布至 R2。 |
| `GET /privacy`, `/terms`, `/*.txt` | 靜態資產路由 | Clean URL 映射至 `.html`，`.txt` 強制注入 `content-type: text/plain; charset=utf-8`。 |

---

## 第三章：目前所有資料資產清冊與核心基準數據

### 3.1 APK 內建唯讀資產（未壓縮 `mmap`）

由 `:app` 的 `stageLexiconAssets` 複製自 `lexicon-pipeline/out`（重建來源）至 `android-app/app/src/main/assets/`；全部 7 份核心二進位／詞庫／VAD 資產已透過 `.gitignore` 白名單納入 Git 追蹤並由 `verifyLexiconAssets`（`mustRunAfter(stageLexiconAssets)`）強制檢查，由 `androidResources.noCompress` 鎖定 `fkdict`, `txt`, `ocd2`, `json`, `onnx` 不壓縮：

| APK `assets/` 相對路徑 | 檔案大小 | 來源與用途 |
| :--- | :---: | :--- |
| `dicts/data.txt` | `7.34 MB` (`7,692,398 B`) | MIT `McBopomofo` 台灣原生主詞庫 |
| `dicts/associated-phrases-v2.txt` | `3.97 MB` | MIT `McBopomofo` 關聯詞庫（95,579 筆帶逐字注音讀音） |
| `dicts/fk_pinyin.fkdict` | `5.00 MB` | 自 MIT `data.txt` 編譯之零拷貝全拼／雙拼詞庫 |
| `dicts/fk_shorthand.fkdict` | `1.98 MB` | 首碼聲母簡拼與無聲調匹配專用零拷貝詞庫 |
| `dicts/fk_symspell_en.fkdict` | `6.29 MB` | MIT `SymSpell` 82,765 英文詞頻（CC BY 3.0 + SCOWL） |
| `dicts/fk_stroke.txt` | `0.48 MB` | CC0 `han-ideographs-stroke-order` + 台灣字頻排序之 2.9 萬字五筆畫庫 |
| `i18n/app_*.json` | 18 份語系包 | App 19 國介面在地化翻譯資源（含 `zh-tw` 基準共 19 語，由 `verify_app_i18n.py` 稽核） |
| `opencc/*.json` & `*.ocd2` | 約 `1.1 MB`（17 檔） | Apache-2.0 OpenCC（`tw2s`/`tw2sp`/`s2tw`/`s2twp` 與 `.ocd2` 表），延遲載入 |
| `vad/silero_vad.onnx` | `0.61 MB` | MIT Silero VAD 神經人聲降噪過濾模型 |
| `notices/THIRD-PARTY-NOTICES.txt` | — | App 內離線閱覽用之完整開源授權全文 |

### 3.2 選用可下載離線 AI 模型（不內包於 APK）

| 模型套件 | 授權與下載來源 | 確切檔案與位元組大小 | 驗證機制 |
| :--- | :--- | :--- | :--- |
| **X-ASR 中英主力（預設中階）** | Apache-2.0（HuggingFace `csukuangfj2/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03`） | 約 `168 MB`（`175,693,762 B`）：<br>• `encoder-epoch-99-avg-1.int8.onnx` (`161,744,450 B`)<br>• `decoder-epoch-99-avg-1.onnx` (`11,309,084 B`)<br>• `joiner-epoch-99-avg-1.int8.onnx` (`2,581,422 B`)<br>• `tokens.txt` (`58,806 B`) | [VoiceModelDownloader.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/VoiceModelDownloader.kt)＋主行程 `VoiceModelDownloadService`（`dataSync` FGS，`.staging_<packId>/resume.json` 側車續傳）強制 HTTPS-only（Host 白名單）＋ 逐檔 **512-bit SHA-512 ＋ 512-bit BLAKE3 雙雜湊**（`fk_signer hash` 驗證釘死）後原子搬移至 `filesDir/models/x-asr-zh-en-punct-int8`：<br>• `encoder`: `BLAKE3=1bf908f8…6acee54`｜`SHA-512=96c4f42f…7f147b6`<br>• `decoder`: `BLAKE3=b6eabffb…e1b3472`｜`SHA-512=cf64d7b3…3f9fb1d`<br>• `joiner`: `BLAKE3=752eb858…24c249e`｜`SHA-512=35899061…c2c24`<br>• `tokens`: `BLAKE3=b9b29cc3…f9bac87`｜`SHA-512=34477f7f…5d270e` |
| **Qwen3-ASR 旗艦多語** | Apache-2.0（HuggingFace `csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25`） | 約 `941 MB`（`987,015,347 B`）：<br>• `conv_frontend.onnx` (`44,148,281 B`)<br>• `encoder.int8.onnx` (`182,491,662 B`)<br>• `decoder.int8.onnx` (`755,914,231 B`)<br>• `tokenizer/merges.txt` (`1,671,853 B`)<br>• `tokenizer/vocab.json` (`2,776,833 B`)<br>• `tokenizer/tokenizer_config.json` (`12,487 B`) | 同上，強制 HTTPS-only ＋ 逐檔 **512-bit SHA-512 ＋ 512-bit BLAKE3 雙雜湊** 通過後原子搬移至 `filesDir/models/qwen3-asr-0.6b-int8`：<br>• `conv_frontend`: `BLAKE3=25d51361…592df7b`｜`SHA-512=8f3149e2…0df65c6`<br>• `encoder`: `BLAKE3=ac4e9a41…84b7ad2`｜`SHA-512=7c3e56d4…10107f`<br>• `decoder`: `BLAKE3=6539d11f…3a0123`｜`SHA-512=7d153766…61a9f0`<br>• `merges`: `BLAKE3=d001c4a6…ccea77`｜`SHA-512=fbbe1cec…6f73`<br>• `vocab`: `BLAKE3=88375329…e2410`｜`SHA-512=6bde91e1…ae3ad1e`<br>• `tokenizer_config`: `BLAKE3=ba9ba411…86fd1`｜`SHA-512=05b01f45…5822` |
| **舊版已除役模型** | Streaming Zipformer-zh-14M / Zipformer-CTC 2025 zh / Whisper-small int8 / FireRedASR2-CTC zh_en | — | 已自下載清單移除，啟動下載器時由 `OfflineModelRegistry.purgeLegacyVoiceModels()` 自動回收舊目錄。 |
| **ML Kit Digital Ink（繁中草書）** | Google ML Kit ToS | 約 `18 MB`（語系 `zh-Hant-TW`） | 由 `:offline_ai` `OfflineHandwritingService` 透過 WorkManager 觸發下載。 |
| **ML Kit Translation（10 語）** | Google ML Kit ToS | `zh / en / ja / ko / th / vi / fr / de / es / id`（每語約 `30 MB`） | 由 `:offline_ai` `OfflineTranslateService` 透過系統 `DownloadManager` 下載；基本頁「一鍵四語」預檢每語 `45 MB` 可用空間。 |

### 3.3 編譯腳本、簽章工具、商店資產與自動化測試清冊

* **詞庫編譯（`lexicon-pipeline/`）**：`build_opencc_dicts.sh`、`build_pinyin_dict.py`、`build_stroke_dict.py`、`compile_fkdict.py`。
* **離線雙簽章工具（[tools/fk_signer.cpp](../tools/fk_signer.cpp)）**：產生 `Ed25519 + ML-DSA-65` 金鑰對與簽署 `manifest.json`。
* **開發輔助腳本（`scripts/`）**：[verify_device_gates.ps1](../scripts/verify_device_gates.ps1)、[push_whisper_model.ps1](../scripts/push_whisper_model.ps1)、[push_zipformer_model.ps1](../scripts/push_zipformer_model.ps1)、[setup_third_party.sh](../scripts/setup_third_party.sh)。
* **設計與商店資產**：[DESIGN.md](../DESIGN.md)（26 套主題完整 Hex 與對比規格）、[04-Google-Play-Store-Listing.md](./04-Google-Play-Store-Listing.md)、`store-assets/`（`keyboard-wander-logo-zen.svg`、`play-icon-512.png`、`play-feature-graphic-1024x500.png`、7 張截圖 `01`～`07`）。
* **自動化測試套件（Android JVM 單元測試＋C++ 測試／壓測＋`verify_repo_hygiene.py`）**：
  * Android JVM：`KeyboardWanderIpcUnitTest.kt`（`:ipc-contract`）、`KeyHitResolverTest.kt` 與 `VoiceSessionControllerTest.kt`（`:ime`）、`BasicSettingsProjectionTest.kt` 與 `FeedbackThrottleTest.kt` 與 `SettingsDownloadCoordinatorTest.kt`（`:app-settings`）。
  * C++：`test_keyboard_wander_core.cpp`、`bench_tw_corpus.cpp`（搭配 `corpus_tw_200.jsonl`）。

### 3.4 C++ 核心實測基準數據（[stage0_pc_gate_report.json](../lexicon-pipeline/out/stage0_pc_gate_report.json)）

| 驗收門禁 | 實測基線數值 | 門檻標準 |
| :--- | :--- | :--- |
| **冷啟動與映射體積** | `cold_start_us = 3,296 µs`（~3.3 ms）｜`mapped_dict_bytes = 16,301,423 B` | 零拷貝 `mmap` 冷啟動 `<= 70 ms` |
| **Gate 1（準確率）** | `full_char_acc = 96.7895%`｜`full_sent_top1 = 79`｜`shorthand_top3 = 90`｜`mixed_en_top3 = 98` | 達標並保留於每次 C++ 驗證 |
| **Gate 2（解碼延遲）** | `p50_us = 10 µs`｜`p95_us = 127 µs`｜`p99_us = 161 µs` | `p99 < 300 µs`（`da498a4` 實測） |
| **Gate 3（記憶體佔用）** | `total_private_dirty_kb = 1,340 KB`｜`dict_private_dirty_kb = 0 KB`｜`vm_hwm_kb = 20,048 KB` | 詞庫映射 0 KB 髒頁（`da498a4` 實測） |

---

## 第四章：目前所有已實作功能清單

### 4.1 中文與英文輸入模式

* **7 種中文模式**：標準大千 41 鍵（首碼聲母簡拼、無聲調多音節精準匹配、`zhuyinShorthandEnabled` 可選關閉無聲調簡拼、左上角 SwiftKey 風格浮動注音膠囊）、倚天 26 鍵、許氏 26 鍵、3×4 九宮格注音、五筆畫（2.9 萬字）、26 鍵全拼、雙拼（小鶴／自然碼／微軟／國標）搭配 11 組模糊音自由勾選。
* **英文、數字與智慧切盤**：QWERTY `SymSpell` 建議列、預設 `englishAutoCorrect = false`（空白鍵保留字面拼字如 `'fo'` 不誤改為 `'of'`）、`zhuyinMixedEnglish` 預設關閉以確保純注音開箱即用、Email 欄位本地網域記憶建議；密碼框自動彈出頂部 `1~0` 專用數字列、純數字／金額／電話／日期欄位自動切換 `NUMPAD`。

### 4.2 滑行輸入、手勢與防誤觸

* **雙語離線滑打**：英文 QWERTY 與注音（大千 41／倚天 26／許氏 26）離線滑行輸入，提供軌跡線開關與三段靈敏度。
* **效率手勢**：空白鍵左右滑移游標、退格鍵（`⌫`）左滑整詞快速刪除、雙擊空白鍵句號、按鍵下拉直接輸入符號、長按毫秒調節（`150–650 ms`）、候選列兩側 `[◄]` / `[►]` 微調。
* **`[123]` 八方向十字快捷盲撥**：8 方向可自由綁定 14 種動作（設定、翻譯、語音、手寫、剪貼、繁簡、隱身、調尺寸、切中排、表情、風格、單手、漂浮、停用）。
* **防誤觸保護與四邊現場拖拉**：以物理鍵帽間距（`keyGapDp` / `rowGapDp`）、8 方向縫隙邊界偵測（`keyGapBoundarySensing`）、光學字心置中（`CornerLegendLayoutMath`）、36 點空間觸控偏置校正（`±6.0 dp`）＋分排垂直偏移補償＋大千 41 合法下一鍵邊界重力（`ZhuyinLegalNextKeys`）取代早期 `keyHitInsetPercent`；左右防手機殼對稱保護留白（`sideEdgePaddingDp` `0..20 dp`，預設 `4 dp`，與鍵盤主體、工具列、候選列、語音條、翻譯條、緊湊條及浮動注音膠囊對齊且維持滿版底色無缺口，並同步納入 `displayCutout` 與邊緣手勢排除區）；SwiftKey 風格真鍵盤四邊拖拉高度、底部抬高（`0..160 dp`，預設 `0 dp`）與單手／浮動三模式獨立調整，即時數值膠囊置於紅框上方免手指遮擋。

### 4.3 主題、繁簡轉換與純離線配件

* **26 套 WCAG AA 內建主題**：含 `system_auto` 與 6 款精選推薦，皆通過 `>= 4.5:1` 對比測試；搭配無段高度（`75–140%`）、字體（`80–140%`）、候選字（`14–32 sp`）、圓角（`0–14 dp`）、震動（`5–40 ms`）與按鍵音量（`0–100%`）。
* **OpenCC 繁簡與離線配件**：工具列一鍵 `[繁 / 簡]`（含 `openccRegionalIdioms` 兩岸慣用詞開關）；純離線 Unicode Emoji 與顏文字面板（**無線上 GIF 搜尋**）；雙欄裝甲剪貼簿（RAM 暫存自動焚毀 + `AES-GCM` 加密釘選，略過 `EXTRA_IS_SENSITIVE`）。

### 4.4 雙離線語音（＋Google 系統語音）、離線手寫與即時翻譯（全隔離 `:offline_ai`）

* **雙離線模型＋Google 系統語音與高對比膠囊**：① 中階 **X-ASR**（中英主力、零幻覺、`~168 MB`）、② 旗艦 **Qwen3-ASR**（多語／台語／粵語、`~941 MB`）、③ 用戶自主開啟之 Google／系統語音（透過 `GoogleSystemSpeechBridge` 保留於鍵盤 `VoiceBarView` 內不跳離 IME，依當前鍵盤語系自動傳遞 `speechLocale`）；工具列 `[a文]` 右側常駐語音鈕（未載包半透明引導，密碼／裝甲自動隱藏）；10 色自選高對比收音膠囊（`>= 3.0:1` 含 11 條細密純白動態聲波）、靜默自動停錄（`5–15 秒`，預設 `8 秒`）、緊湊雙列候選模式與顯式引擎確認 UI。
* **離線手寫與翻譯**：全螢幕及鍵盤半透明疊寫、10 色筆跡、自動上屏毫秒（`400–1600 ms`）與自適應節奏、單字候選標註台灣注音讀音；10 國離線雙向即時翻譯（譯為 `zh` 時自動執行 OpenCC 轉台灣正體）。

### 4.5 四分頁設定中心與安全裝甲

* **`基本｜進階｜操作教學｜贊助`**：`基本` 頁提供 3 步啟用導引、隨手試打輸入條、本機 4 卡＋選用離線包 2 卡，以及覆寫進階值時的 5 秒單步欄位級 `[復原]` 橫條；`進階` 頁採延遲載入承載 3 群組 9 折疊分類、`.keyboardwanderbak` 加密備份還原、本地檔案 512-bit 雜湊審計、Zero-PII Debug 報表與離線開源授權頁。
* **安全裝甲**：密碼／OTP／信用卡框、`IME_FLAG_NO_PERSONALIZED_LEARNING`、[FinancialArmorRegistry.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/FinancialArmorRegistry.kt)（60+ 台灣銀行／行動支付／加密錢包／密碼管家清單）、手動隱身模式與 Direct Boot (`BFU`) 唯讀保護，`< 1ms` 凍結學詞並隱藏語音；設定頁強制 `FLAG_SECURE`、`HIDE_OVERLAY_WINDOWS` 與 `setFilterTouchesWhenObscured(true)`。

---

## 第五章：不可違背的工程、資安與合規規範

### 5.1 Gate 4 自動化物理隔離與 16 KB ELF 門禁

| 門禁代號 | 執行機制 | 強制檢查內容 |
| :--- | :--- | :--- |
| **Gate 4A** | `:app:verifyStage0Isolation` / `verifyReleaseIsolation` | 檢查合併 `AndroidManifest.xml` DOM：`allowBackup="false"`、`usesCleartextTraffic="false"`、Release 非 debuggable、`:ime` 必開 `directBootAware="true"`、0 個 `datatransport`、全部 `androidx.work.*` / `com.google.mlkit.*` / `com.keyboardwander.offlineai.*` 必釘 `:offline_ai`。 |
| **Gate 4B** | `:ime:verifyImeClasspathDebug` / `Release` | `:ime` 執行期 Classpath 改採**嚴格白名單（allowlist）**鎖定：僅允許專案內部 5 模組（`:ime`、`:core-ffi`、`:ipc-contract`、`:pixel-board`、`:multilingual`）、`net.zetetic:sqlcipher-android`、`androidx.sqlite:sqlite(-android)`、`androidx.annotation:annotation(-jvm)`、`org.jetbrains.kotlin:kotlin-stdlib` 與 `org.jetbrains:annotations`；任何其他依賴（含網路、GMS、ML Kit、Billing、Firebase、Compose、`:app-settings`、`:offline_ai`）一律建置失敗。 |
| **Gate 4C1** | `:app:verifyStage0Isolation` / `verifyReleaseIsolation` | 逐模組掃描 `:ime`、`:core-ffi`、`:ipc-contract`、`:pixel-board`、`:multilingual` 全部 `.class` 位元組碼（每模組強制 `> 0` 檔），禁止出現 `java/net/*`、`javax/net/ssl`、`okhttp3/`、`android/webkit/WebView`、`com/google/android/gms/ads`、`com/android/billingclient/`、`com/google/mlkit/`、`com/google/android/datatransport/`、`android/speech/SpeechRecognizer`、`android/speech/RecognitionListener`。 |
| **Gate 4C2** | `llvm-nm -D -u`（`arm64-v8a` & `x86_64`） | 掃描 `libkeyboard_wander_jni.so`、`libsqlcipher.so`、`libkeyboard_wander_pcm_wipe.so`（含 Release stripped `libkeyboard_wander_jni.so`）不得出現 `socket`、`connect`、`getaddrinfo`、`getnameinfo`、`sendto`、`recvfrom`、`sendmsg`、`recvmsg`、`SSL_`、`curl_`；`dlopen`/`dlsym` 改採最小白名單，僅允許 `libkeyboard_wander_jni.so`（OpenCC／`liboqs`／`libc++`）與 `libsqlcipher.so`（SQLite 擴充入口）。 |
| **Gate 4C3** | `llvm-readelf -l`（`arm64-v8a` & `x86_64`） | 所有 `.so` 的 ELF `LOAD` 區段對齊必須 `>= 0x4000`（16 KB 頁面對齊）。 |
| **Gate 4D** | `scripts/verify_device_gates.ps1` | 實機 `dumpsys netstats detail uid=<uid>` 正常使用期間必須為 **0 bytes TX / 0 bytes RX**。 |

### 5.2 開源授權紅黑榜與三處同步規則

* **核准商用授權**：`MIT`、`BSD 2/3-Clause`、`ISC`、`Apache-2.0`、`CC0-1.0`、`Unicode v3`、`Google ML Kit Terms of Service`。
* **絕對禁用紅榜**：`GPL-2.0 / GPL-3.0`（如 `rime-ice`、`HeliBoard`）、`LGPL`、改作打包 `CC BY-ND`（如教育部國語辭典／萌典原始釋義），以及 `CC BY-NC`／Research-only 權重。
* **三處授權檔強制同步**：凡異動開源組件或模型，必同步更新：
  1. [THIRD-PARTY-NOTICES.txt](../THIRD-PARTY-NOTICES.txt)
  2. [android-app/app/src/main/assets/notices/THIRD-PARTY-NOTICES.txt](../android-app/app/src/main/assets/notices/THIRD-PARTY-NOTICES.txt)
  3. [web-site/THIRD-PARTY-NOTICES.txt](../web-site/THIRD-PARTY-NOTICES.txt)（並同步檢視 [web-site/terms.html](../web-site/terms.html) 與 [THIRD_PARTY_LICENSES.md](../THIRD_PARTY_LICENSES.md)）。

### 5.3 跨行程契約、UI 與維運憲法

1. **原子更新與分層記憶**：跨行程設定一律用 `KeyboardWanderPrefs.updateAtomic()`；純設定頁 UI 記憶存於 `SettingsUiStore`（CE），不寫進 `KeyboardWanderPrefs`。
2. **原生渲染與對比守則**：`:ime` 嚴禁 Jetpack Compose；全面採原生向量圖示（De-Emojification，不用系統 Emoji 當 UI 按鈕）；任何新增主題或語音膠囊色必須通過 `KeyboardWanderIpcUnitTest` WCAG 對比檢測（`>= 4.5:1` / `>= 3.0:1`）。
3. **維運與防禦紅線**：`ManifestUpdater` 維持 Fail-Closed 雙簽章；僅支援純數據宣告式熱修（禁下發可執行碼）；`wrangler.toml` 絕不可綁定 `kiliancraft.com` 或 `www.kiliancraft.com`；App 內嚴禁外部讚賞或付款連結。

---

## 第六章：專案進度總盤點、上架待補項與文件漂移提醒

### 6.1 目前進度狀態

* ✅ **已完成並進入 Android 封測（Stage 0 ＋ Stage 1 ＋ Phase 1–3D ＋ M0–M4 ＋ `v1.5.80 / 159`）**：C++ 核心引擎（ABI v7、統一權重 `CompositeLanguageModel`）通過 PC Gate 1–4；Android 三行程完整版（Prefs v34 / EncryptedUserDb v3 / 6 支 AIDL / `kw.multilingual=true` 整合 **15 國亞歐語系 · 18 版面** `:multilingual`、5 語快選膠囊與 R2 `ja_mozc_v1.fkdict` `v2026123001`）、Play Billing 9.2.1、選用 Play Publisher 4.1.2（已強制串接 `verifyReleaseIsolation`）、離線雙簽抗量子根公鑰（`v1.5.70` 起釘選）、商店資產包與 Cloudflare Workers/D1/R2/Zero Trust 後台皆已就緒（最新明細見 `docs/06`）。
* ⏳ **封測／正式上架前尚待補齊項目**：
  1. **Play Console 封測驗證與內購商品啟用**：個人帳號須跑滿封閉測試規則，並在後台建立啟用 3 個同名消耗型商品 ID（`keyboardwander_tip_coffee` / `boba` / `armor`）。
  2. **AdMob 啟用決策**：目前封測版無 AdMob SDK（`app-ads.txt` 僅預留）；若日後啟用 `npa=1` 橫幅，僅限 `:app-settings` 並須同步更新 Play Data Safety。
* 📋 **後續藍圖階段**：**V1.1 注音升級**（見第八章與 [zhuyin_transposition_and_segment_editing.md](./designs/zhuyin_transposition_and_segment_editing.md)）、**Stage 2**（iOS UIKit `<= 40MB` + `WhisperKit`）、**Stage 3 後續擴充**（粵拼 `kind=8`、日文 12 鍵 Flick、RTL 語系等）。

### 6.2 已知文件與工作區狀態漂移提醒

* **版本號漂移（已於 `2026-12-21` 修正）**：[THIRD_PARTY_LICENSES.md](../THIRD_PARTY_LICENSES.md) 已同步至 `sqlcipher-android:4.22.0`、`androidx.sqlite:sqlite:2.7.1`、`sherpa-onnx:2.0.4`、`billing:9.2.1`、`work-runtime:2.12.0` 與全部 4 套離線語音包，並納入 `scripts/verify_repo_hygiene.py` 自動檢查。
* **藍圖描述差異**：`MASTER-BLUEPRINT.md` 原文提及 `librime` 與設定頁 AdMob，實作上分別為自研 MIT 零拷貝 `PinyinEngine` 與「僅預留 `app-ads.txt` 尚未接 SDK」（已於藍圖補註）。
* **系統面強化完整規劃**：Phase 1 → Phase 4 系統面升級規格詳見 [system_hardening_and_decoding_upgrade.md](./designs/system_hardening_and_decoding_upgrade.md)。

---

## 第七章：歷史封測前已修復 Bug、系統衝突與防復發守則（`v0.6.1 → v1.5.80` 演進與封存紀錄）

### 領域 A：AGP 9.5.3、Gradle 9.6、R8 Full Mode、ML Kit 與 WorkManager 地雷

* **A1 — R8 Full Mode 剝除反射預設建構子與空 ProGuard AAR（`c0e41ec` v1.3.9）**
  * **現象**：Debug 版手寫、翻譯與語音正常，Release minified APK/AAB 一呼叫即因反射找不到 `<init>()` 或 JNI 找不到類別崩潰。
  * **根因**：AGP 8+/9+ R8 Full Mode 會把舊 AAR 裸寫 `-keep class ...` 的預設建構子剝除（破壞 `MlKitComponentDiscovery`、`RoomDatabase`、`WorkManager` Worker）；且 `sherpa-onnx-2.0.4.aar` 內附空的 `proguard.txt`。
  * **防復發鐵律**：持續於 [offline_ai/consumer-rules.pro](../android-app/offline_ai/consumer-rules.pro) 顯式保留所有反射類 `public <init>(...)` 與 `com.k2fsa.sherpa.onnx.**`；**每次發封測前必用 minified Release 版實測手寫、翻譯與語音**。
* **A2 — WorkManager 元件喚醒主行程或 `:ime` 導致崩潰（`99c093d` v1.3.10）**
  * **現象**：開機／網路變更廣播或 `JobScheduler` 冷啟時在錯誤行程觸發 WorkManager 初始化。
  * **防復發鐵律**：維持移除 `androidx.work.WorkManagerInitializer`、Manifest 全數 7 個 WorkManager `BroadcastReceiver` 與 3 個服務釘在 `android:process=":offline_ai"`（`directBootAware="false"`），並由 `KeyboardWanderApplication` 提供延遲 `Configuration.Provider` 設定 `setDefaultProcessName("$packageName:offline_ai")`（誤入 `:ime` 立即拋例外阻擋）。
* **A3 — WorkManager 異常連帶癱瘓離線翻譯與 Clearcut 偷渡（`99c093d` v1.3.10）**
  * **防復發鐵律**：[OfflineAiMlKitBootstrap.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineAiMlKitBootstrap.kt) 維持 `ensureMlKitContext()`（翻譯用，走系統 `DownloadManager`）與 `ensureWorkManager()`（手寫用）雙鎖分離；嚴禁刪除 Manifest 中針對 3 個 `datatransport` 元件的 `tools:node="remove"`。
* **A4 — 手寫／翻譯下載途中遭 60 秒 Idle TTL 砍死（`99c093d` / `basic_advanced_settings_and_voice_ui.md`）**
  * **防復發鐵律**：維持 `downloading`（手寫）與 `activeDownloadCount > 0`（翻譯）守衛使 `idleShutdown` 跳過回收；`checkModelReady()` 絕不提前建立 `DigitalInkRecognizer`。
* **A5 — AGP 9 升級建置與 Gate 4C1 路徑掃描衝突（`7f6376f` v1.3.2）**
  * **現象**：升級 AGP 9.5.3 後原 `org.jetbrains.kotlin.android` 外掛、`kotlinOptions`、`android.ndkDirectory` 失效，且原本只掃 `tmp/kotlin-classes` 會漏掃內建 Kotlin 編譯輸出。
  * **防復發鐵律**：使用 AGP 內建 Kotlin 與頂層 `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }`；Gate 4C1 必須保留掃描 `build/intermediates/built_in_kotlinc/<variant>`；NDK 路徑由 `ANDROID_SDK_ROOT`／`ANDROID_HOME`／`local.properties` 組合取得。
* **A6 — Gradle 9 跨專案組態鎖衝突（`7f6376f` v1.3.2）**
  * **現象**：`:app` 在 execution 階段直接讀取 `project(":ime").configurations` 觸發 Gradle 9 專案鎖定衝突。
  * **防復發鐵律**：Gate 4B 任務（`verifyImeClasspathDebug` / `Release`）必須定義在 `:ime/build.gradle.kts` 內部，再由 `:app` 透過 `dependsOn` 串接。

### 領域 B：跨行程偏好、Direct Boot (`BFU`) 與 SQLCipher / KeyStore 地雷

* **B1 — SQLCipher `PRAGMA` 呼叫 `execSQL()` 崩潰導致加密庫無法掛載（`a7d7297` v1.0.5）**
  * **現象**：部分 `PRAGMA`（如會回傳結果列者）在 `SQLCipher` 下呼叫 `execSQL()` 會拋例外導致 `fk_user.db` 掛載失敗。
  * **防復發鐵律**：會回傳結果的 `PRAGMA` 一律使用 `rawQuery()` 並完整讀取游標；維持 StrongBox → TEE 兩段式硬體金鑰自動回退。
* **B2 — 設定頁整檔覆蓋吃掉 `:ime` 原子學習欄位（`919d572` / `99c093d`）**
  * **防復發鐵律**：`:app-settings` 禁止整檔呼叫 `KeyboardWanderPrefs.save()`，一律改用 `updateAtomic()`；`RESIZE_TRIGGER_FILE` 寫入亦須經 `writeAtomicLocked`。
* **B3 — 同秒等長寫入命中過期快取與讀檔失敗歸零（`6269871` / `99c093d`）**
  * **防復發鐵律**：`fileStamp()` 維持 `Files.readAttributes` 完整 `FileStamp(fileKey, epochSec, nano, size)`；`loadFromFile()` 讀檔失敗時保留既有快取、絕不以預設值覆寫 `prefsCache`。
* **B4 — BFU 未解鎖崩潰、Android 12–14 KeyStore Bug 與每鍵資料庫風暴（`6885112` / `3fd20e2` / `6c9abda`）**
  * **防復發鐵律**：任何 CE 檔案／模型／DB 必先確認 `UserManager.isUserUnlocked`；`setUnlockedDeviceRequired(true)` 僅於 `API >= 35` 且安全鎖屏啟用（避開 Android 12–14 系統 Bug）；熱路徑僅查 RAM 快取、學習寫入採非同步批次刷新。

### 領域 C：語音子系統、IPC 斷線與隱私防洩漏地雷

* **C1 — `:ime` 誤引用 `SpeechRecognizer` 違反零聯網憲法（`3fd20e2`）**
  * **防復發鐵律**：Google 系統語音亦必須統一經由 `:offline_ai` 的 `GoogleSystemSpeechBridge` 代理，`:ime` 嚴禁引用 `android.speech.*`（由 Gate 4C1 鎖死）。
* **C2 — Google `SpeechRecognizer` 中間結果重複貼字（`9e7b883`）**
  * **防復發鐵律**：中間結果一律發 `VoiceContract.PHASE_PARTIAL (0)` 走 composing 覆蓋，定稿才發 `PHASE_FINAL_REPLACE (1)`。
* **C3 — 手動停錄與靜默超時混淆、打字或重啟重設靜默計時（`e051eeb` / `7613204` v1.3.5）**
  * **防復發鐵律**：維持 `STATE_PAUSED_MANUAL (4)` 與 `STATE_CLOSED_SILENCE_TIMEOUT (5)` 分離；手動打字（`interruptCurrentUtterance`）與 Google 重啟（`onReadyForSpeech`）絕不重設靜默起算點。
* **C4 — `:offline_ai` 回收 `DeadObjectException`、背景 RAM 駐留與跨框誤注入（`f50f92f` / `99c093d` / `6c9abda`）**
  * **防復發鐵律**：[VoiceSessionController.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceSessionController.kt) 維持單次重綁復原與單調遞增 `input_session_nonce`；閒置逾時主動解綁 `:offline_ai` 釋放 150–300 MB RAM；進密碼／裝甲態立斷麥克風並執行 `NativePcmWipe` 原生歸零。
* **C5 — 播片連切麥克風主執行緒 IPC 凍結、搶鎖、跳板搶焦點、作廢 ONNX 堆積與關閉後自我清除快取累格（`acdd14e` / `9daa2f2` v1.4.0）**
  * **現象**：邊播 YouTube 連續長壓 `,` 反覆開關麥克風後短暫全螢幕無回應，且關閉語音／關閉鍵盤／關閉手寫後打字反應短暫變頓；[KeyboardWanderPrefs.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt) 的 metrics `fsync()` 與 `loadFromFile()` 亦共用單一鎖。
  * **防復發鐵律**：
    1. `:ime` 禁於主執行緒執行阻塞 Binder IPC 或磁碟 I/O：語音控制改經 `VoiceServiceTransport.runIpc` 單線程 FIFO 派發（含 `bindGeneration` 防過期回寫與取消回滾）、[IHandwritingService.aidl](../android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/IHandwritingService.aidl) `releaseModel()` 與 [ITranslateService.aidl](../android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/ITranslateService.aidl) `releaseTranslators()` 改為 `oneway`、`prefsLock` 與 `metricsLock` 徹底分離，且 `onStartInputView()` 改於 `ioExecutor` 背景更新就緒狀態與調整旗標。
    2. 預熱升級禁掉 refcount：`prewarmConn` 與 `voiceConn` 分離，`bindServiceSafe(important = true)` 先行綁定後再釋放 `prewarmConn`；[VoiceTrampolineActivity.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/VoiceTrampolineActivity.kt) 鎖定 `1x1` ＋ `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`；`fgsPromoteLatch` 覆寫／`killAudioSession()`／`onDestroy()` 必立即 `countDown()`。
    3. `:offline_ai` `sessionLock` 禁抱硬體／AMS 呼叫：`AudioRecord` 建構／啟動／釋放與 `stopSignalWorker` 全數移出 `sessionLock`（移除易撞播片音訊路由的強制 AEC/AGC），`killAudioSession()` 不再同步搶 `vadLock`，並透過可取消且有上限的 `CancellableDecodeTask`（`MAX_PENDING_DECODE_TASKS = 2`、背景執行緒優先權、`numThreads = 2`）於佇列清除與執行前檢查搶先退出且必經 `NativePcmWipe.scrub()` 歸零。
    4. 嚴禁於正常關閉 UI 時呼叫 `engine?.trimMemory(1)`：僅保留系統 `onTrimMemory(level >= TRIM_MEMORY_BACKGROUND)` 時修剪 C++ OpenCC 與 `char_readings_` 快取；`:ime` 閒置解綁縮短為 `50_000L`（`:offline_ai` `IDLE_TTL_MS = 45_000L`）並於 `TRIM_MEMORY_RUNNING_LOW` 主動釋放閒置模型；`toggleVoice()` 維持 `350 ms` 防連點冷卻。

### 領域 D：IME 初始化、手寫 GPU 效能、主執行緒流暢度與觸控 UI 地雷

* **D1 — Kotlin `init` 順序導致 `CandidateBarView` NPE（`ade8c02` v0.6.1）**
  * **防復發鐵律**：`View` 物件池屬性必須宣告於 `init {}` 區塊之前。
* **D2 — `CandidateBarView` 回收膠囊寬度卡死不縮小（`4b2383b` v1.3.4）**
  * **防復發鐵律**：直向 `LinearLayout` 卡片內 `mainTv`/`subTv` 必顯式設 `LayoutParams(WRAP_CONTENT, WRAP_CONTENT)`，伸展模式依 `paint.measureText` 計算權重。
* **D3 — 全螢幕手寫 Skia GPU Path-Atlas 暴漲、30fps 重繪與高筆畫凍結（`ebee604` / `ee6e9c2` v0.9.3–0.9.4）**
  * **防復發鐵律**：使用批次 `canvas.drawLines()` 零 Path 繪製、vsync 合併與零 CPU 自動提交計時器；保持 `8192 pts / 256 strokes` 安全上限與 Watchdog/空候選畫布清理；丟棄過期 ML Kit 請求。
* **D4 — 主執行緒打字掉幀（`7fdfebf`）**
  * **防復發鐵律**：震動維持非同步執行；左上浮動注音條保持固定預留高度（避免 `requestLayout`）；`Enter` 無組字走快速透傳；候選列僅做增量 Diff 更新。
* **D5 — 切模式殘影、工具列鎖死、PIN 開表情與拖拉遮擋（`e307e0f` / `3fd20e2` / `dbc68cd` / `c37e620`）**
  * **防復發鐵律**：切語言／符號／快捷貼上必呼叫 `commitActiveComposingIfAny()`、`clearStrokeComposing(commitTop = true)`、`clearGlideAlternatives()` 並清中文下詞預測；`TopToolbarView.showStatus()` 必傳 `autoDismissMs` 防鎖死工具列自動收合；PIN 密碼框禁開 Emoji；候選列右緣限位防過度捲動；拖拉即時數值膠囊位於紅框上方。
* **D6 — 資源洩漏、觸控防誤觸走樣與 API 37 挖孔遮擋（`0190566` / `74e3ebd`）**
  * **防復發鐵律**：`ioExecutor` 採 `ThreadPoolExecutor.DiscardPolicy()` 且 `onDestroy()` 完整釋放 `keyboardView`/`clipboardMgr`/`FeedbackHelper`；`KeyHitResolver` 僅縮不可見熱區並以最近邊平方距離修正寬窄鍵中心偏移；視窗 insets 必含 `WindowInsets.Type.displayCutout()`。

### 領域 E：輸入語意與設定頁同步衝突地雷

* **E1 — 英文自動糾錯誤改衝突（`cbb9fb1` v1.1.1）**
  * **現象**：輸入 `'fo'` 按空白被自動強制改寫為 `'of'`。
  * **防復發鐵律**：保持 `englishAutoCorrect` 預設 `false`，且基本頁「智慧聯想與拼字建議」不連動修改 `englishAutoCorrect`。
* **E2 — 基本頁簡化選項 vs 進階頁細調值的覆寫衝突（`919d572` / `basic_advanced_settings_and_voice_ui.md`）**
  * **防復發鐵律**：透過純 Kotlin `BasicSettingsProjection` 做無彈窗投影搭配 5 秒底部欄位級 `[復原]` 橫條，絕不回復已被刪除的硬編碼 `VisualKeyboardResizeCard.kt`（曾截斷 `75..140%` 與 `0..160dp` 進階尺寸）。
* **E3 — 0 離線模型切 Google 語音導致無法下載的死鎖衝突（`919d572`）**
  * **防復發鐵律**：切至 Google 語音時下方離線雙包區僅降飽和提示非使用中，**絕不隱藏或收合**。

### 領域 F：設定頁連點、旋轉恢復與 Google Play Billing 9.2.1 競態地雷

* **F1 — Toast 排隊連彈、AlertDialog 堆疊與 RadioGroup 重入（`56f4fcf` / `c0e41ec` / `99c093d`）**
  * **防復發鐵律**：所有回饋與鎖鈕一律經 [SettingsFeedbackGuard.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsFeedbackGuard.kt)（綁定 Activity ID 與 per-key 鎖）；程式化刷新控制項必先擋下監聽器重入。
* **F2 — 旋轉中斷下載與 Deep-Link 重複跳轉（`07b8f82` / `99c093d`）**
  * **防復發鐵律**：下載觀察者集中於 `SettingsDownloadCoordinator` + `VoiceModelDownloader`（含 `isCancelling`）；`SettingsActivity` 維持 `configChanges` 並於消費後清除 Intent Extra 且不覆寫 `last_primary_tab`。
* **F3 — Play Billing 8+/9+ API 變更與 `PENDING` 訂單競態（`cfea568` / `0190566`）**
  * **防復發鐵律**：保持 `.enableAutoServiceReconnection()` 與 `queryProductDetailsResult.productDetailsList` 新介面；Activity 建立即背景連線對帳未結算 `PENDING` 訂單；以 `consumingNotifyFlags` 防 `onResume()` 與 `PurchasesUpdatedListener` 重複核銷或漏彈通知；所有非同步回調必檢 `destroyed || activity.isFinishing || activity.isDestroyed`。

### 領域 G：打包安全、16 KB 對齊、品牌遷移與雲端維運地雷

* **G1 — 壓縮失效、多餘 C++ 包肥、DSE 優化清零與 Manifest OOM（`c704de7` / `app/build.gradle.kts`）**
  * **防復發鐵律**：`noCompress` 保留 `fkdict/txt/ocd2/json/onnx`；排除 16.65 MB `libsherpa-onnx-c/cxx-api.so`；全數 `.so` 滿足 `0x4000` 對齊；金鑰與密碼清零必用 `fk_secure_zero`（`sodium_memzero`）防 `-O2` 編譯器 Dead Store Elimination 移除清零；`ManifestUpdater` 限制 `512 KB` 串流讀取上限。
* **G2 — Cloudflare 純文字亂碼與網域誤綁（`e3961f4` / `c2ffa9f`）**
  * **防復發鐵律**：`.txt` 靜態資產強制附帶 `charset=utf-8`；`wrangler.toml` 絕不綁定 `kiliancraft.com` 或 `www.kiliancraft.com`。

---

## 第八章：已知待解設計衝突與 V1.1 封測後升級規劃

> **目前狀態（2026-12-18）**：V1.1 三大注音核心升級（見 [zhuyin_transposition_and_segment_editing.md](./designs/zhuyin_transposition_and_segment_editing.md) 與 [MASTER-BLUEPRINT.md](../MASTER-BLUEPRINT.md)）已**依 Phase A（`23ed8de`）→ Phase B（`c6726bc`）→ Phase C 全數於程式碼實作完成並通過 WSL Gate 1–4、Android JVM 單元測試與 Debug／Minified Release Gate 4 隔離驗證（尚未升版號亦待下一次打包實機回歸）**。

### 8.1 三大 V1.1 核心規劃重點與防回歸約束

1. **大千 41 鍵「聲韻母按反」自動重排容錯（旁路 `Track R`）**：
   * **現行問題**：因多數介音（`ㄧ/ㄨ/ㄩ`）與韻母本身即為合法一聲漢字，高速雙拇指搶拍敲成 `ㄜㄓˋ`（想打「這」）、`ㄠㄏˇ`（想打「好」）、`ㄍㄤㄨ`（想打「光」）時，會觸發 `Track A` 提前切斷為兩字。
   * **V1.1 設計**：保留既有正常連打與簡拼邏輯，增設旁路 `Track R`（由旗標 `FK_FLAG_NO_ORDER_TOLERANCE` 控制，預設開啟）：偵測單音節內聲／介／韻按反，檢查在 `Formosa::Mandarin::BopomofoSyllable` 三槽位（聲母／介音／韻母）不重疊且詞庫合法（`hasRealMandarinUnigram`）後納入候選，並依有無多字詞組與詞頻分數仲裁（如 `ㄧㄒㄠˇ` 同時保留「小」與「一小」；已打聲調的 `ㄜㄓˋ` 讓「這」搶下 Top-1；浮動注音條同步呈現糾正後讀音，按 `⌫` 仍依 `key_history_` 逐鍵還原）。
   * **防回歸約束**：**絕對不可破壞正常一聲連打（`ㄓㄉㄠˋ`、`ㄧㄉㄧㄥˋ`）與純聲母簡拼（`ㄋㄕㄅㄕ`）**；凡 `Track A` 兩字構成合法多字詞組時，多字詞優先權必須高於重排單字。
2. **長句分段改詞（複用 McBopomofo `ReadingGrid`）**：
   * **現行限制**：目前點選任何候選詞即整句提交並清空緩衝區，長句前段選錯字無法就地改詞。
   * **V1.1 設計**：複用 [reading_grid.h](../third_party/McBopomofo/Source/Engine/gramambular2/reading_grid.h) 原生 `cursor()`、`candidatesAt()` 與 `overrideCandidate()`：
     * 打單字或點選「全句候選」仍維持**一鍵直接上屏**；
     * 在長句（`>= 2` 段落）中點選「局部候選詞」，僅覆寫並鎖定該段落且重跑 `grid_->walk()`、游標自動移往下一段（不清空整句）；
     * 組字時候選列兩側 `[◄]` / `[►]` 自動切換為「段落游標」（送出 `FK_KEY_MOVE_CURSOR`），輸入框內以底線／選區色標示當前編輯段落，浮動注音條支援點擊音節直接跳轉改詞；最後按空白鍵（位於句尾無待選聲調時）／`Enter`／「整句確認」鍵才一次上屏並將覆寫片段寫入 `SQLCipher` 學習。
   * **防回歸約束**：實作時必須同步將 `FK_ABI_VERSION` 由 `1` 升級為 `2` 並更新 `:core-ffi` JNI 斷言；密碼／裝甲態維持禁止寫入片段學習。
3. **首碼注音「前 1～2 字上下文習慣性關聯」**：
   * **現行斷層**：目前 `predictNext()` 僅在 `!hasActiveComposing` 時生效，一敲下第 1 個注音符號立即退場，且僅截取游標前最後 1 字。
   * **V1.1 設計**：於輸入框組字第 1 鍵讀取游標前 `1～2` 個中文字（`prev2 / prev1`），敲下首碼注音即依三層零拷貝管線排序出詞：
     1. **個人 `SQLCipher` 習慣轉移（`ctx2` / `ctx1` 最高優先）**：例如常在「台北」後按 `ㄐ` 選「捷運」，第 2 次起即自動置頂；
     2. **靜態 `AssociatedPhrasesV2` 前 2 字／前 1 字首碼過濾**：例如「台北」後按 `ㄏ` → 直接把讀音相符的「火車站」推至最前，按 `ㄕ` → 推出「市／市政府／市長」；前 2 字命中不足時自動退階查前 1 字；
     3. **既有單首碼常用字與簡拼在後方兜底**：完整保留原本高頻單字避免新句被卡死，續打第 2 碼或聲調時無縫退出首碼關聯並接回正常組詞。
   * **防回歸約束**：**於 `armorActive || isPasswordField` 時必須傳入空字串，嚴禁讀取前文亦嚴禁讀寫任何個人上下文習慣**。

### 8.2 V1.1 Phase A–C 實作與驗證進度（已完成程式碼落地，待下一次打包實機回歸）

| 階段 | 目標模組 | 狀態 | 核心交付與實際驗證紀錄 |
| :--- | :--- | :--- | :--- |
| **Phase A** | `core-engine/` | **已完成並提交（`23ed8de`）** | 實作 `Track R`、[ReadingGrid](../third_party/McBopomofo/Source/Engine/gramambular2/reading_grid.h) 分段改詞（`FK_ABI_VERSION = 2`）、[user_db.hpp](../core-engine/src/user_db.hpp)（`ctx2`/`ctx1`＋LIFO/多事件佇列）與 `AssociatedPhrasesV2` 首碼過濾；WSL Gate 1–4 全 PASS（`test_keyboard_wander_core` 0 failures、字準率 `96.79%`、Shorthand Top-3 `90.00%`、`p99 = 160 µs`、0 KB 髒頁、0 網路符號）。 |
| **Phase B** | `:ipc-contract`、`:core-ffi`、`:app-settings` | **已完成並提交（`c6726bc`）** | [KeyboardWanderPrefs.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt) 升版至 `v11`（新增 `zhuyinOrderTolerance`、`zhuyinSegmentEditEnabled`、`zhuyinFirstSymbolContextAssoc`）、[EncryptedUserDb.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/EncryptedUserDb.kt) 升 schema `v2`（`idx_selection_boost_ns_key` 索引＋預載保留 `ctx2`/`ctx1`）、[keyboard_wander_jni.cpp](../android-app/core-ffi/src/main/cpp/keyboard_wander_jni.cpp)／[NativeCoreEngine.kt](../android-app/core-ffi/src/main/java/com/keyboardwander/coreffi/NativeCoreEngine.kt) 升級 ABI v2、[ErgonomicsAndGesturesSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ErgonomicsAndGesturesSection.kt) 與 [ZeroPiiDebugSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ZeroPiiDebugSection.kt) 新增開關與零個資診斷欄位。 |
| **Phase C** | `:ime` | **已實作並納入自動化驗證** | 新增 [SegmentEditUiHelper.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/SegmentEditUiHelper.kt) 與 [SegmentEditUiHelperTest.kt](../android-app/ime/src/test/java/com/keyboardwander/ime/SegmentEditUiHelperTest.kt)；於 [KeyboardWanderImeService.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 與 [CandidateBarView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/CandidateBarView.kt) 落地段落高亮、`✓` 整句確認卡、`[◄]/[►]` 雙模分流、可點擊浮動注音條（`TOUCHABLE_INSETS_REGION` 僅涵蓋膠囊矩形）、第 1 鍵前文快照（密碼／裝甲態隔離）與 `popAllLearnedEvents()` 批次學習，待實機（LINE / Chrome / 記事本）回歸驗證。 |

### 8.3 已實作待實機回歸：移除左下角 `[中/En]` 保護框（改由全域不可見內縮統一取代）

* **變更原因**：`v1.3.11 (56)` 已實作全鍵盤可調式「不可見按鍵內縮」（`keyHitInsetPercent`，`0%～20%`，預設 `5%`）與防滑動遲滯；左下角 `[中/En]` 原本專屬的視覺保護框（`langFrameW ≈ 4.2 dp`）在功能上與全域內縮重疊，故移除該專屬保護框，讓 `[中/En]` 恢復與相鄰功能鍵一致的鍵帽外觀，並統一由 `keyHitInsetPercent` 控制防誤觸。
* **目前狀態**：**已於程式碼實作並通過 JVM 單元測試與 Gate 4（Debug）驗證（含設定頁即時預覽同步移除，尚未升版亦待下一次打包實機回歸）**。
* **已落地變更清單**：
  1. [KeyboardCanvasView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardCanvasView.kt)：已移除 `langFrameFillPaint`、`langKeyBorderPaint`、`langBorderRect`、`langFrameW` 與 `MODE_TOGGLE_ZH_EN` 雙層保護框／內縮 `contentRect` 繪製分支，改與一般功能鍵共用 `box.rect` 繪製（保留簡體模式右上角 `"簡"` 徽章），並移除傳入 `computeHitBounds()` 的 `langFrameInsetPx`。
  2. [KeyboardPreviewOverlayView.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/KeyboardPreviewOverlayView.kt)：已同步移除設定頁即時尺寸預覽中的 `[中/En]` 雙層保護框繪製。
  3. [KeyHitResolver.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyHitResolver.kt)：已移除 `computeHitBounds()` 內 `isLangToggle && langFrameInsetPx > 0f` 覆寫與 `findKeyIndex()` 在 `0%` 模式下針對 `isLangToggle` 的專屬死區／排除判斷，讓所有按鍵統一走 `insetPercent` 與最近邊距離邏輯。
  4. [KeyHitResolverTest.kt](../android-app/ime/src/test/java/com/keyboardwander/ime/KeyHitResolverTest.kt)：已改以 `unifiedHitInsetHandlesZeroAndFivePercentConsistentlyWithoutSpecialFrame` 驗證 `0%`/`5%` 統一內縮規則。
  5. **文件與實機回歸**：已同步更新第四／九章敘述；實機回歸仍須於 `keyHitInsetPercent = 5%`（預設）與 `0%` 兩檔實測左下角高速打字手感，確認移除保護框後不引發 `[中/En]` 誤觸切語系。

### 8.4 已修復待實機回歸：邊播影片快速開關麥克風導致螢幕短暫無回應與鍵盤變頓

* **觸發情境與現象**：背景／同時間播放 YouTube 影片時，連續長壓 `,` 反覆開關麥克風數次後，會發生：（1）整個螢幕短暫無法點擊、無回應；（2）過段時間後鍵盤反應變頓，需等數秒後才恢復正常。
* **目前狀態**：**已於程式碼完成五大架構修復（見第七章 `C5`）並通過 `:ipc-contract` / `:app-settings` / `:ime` JVM 單元測試與 Gate 4（Debug／Release R8＋16 KB ELF）隔離驗證（尚未升版號亦尚未重新打包 AAB，待下一次打包實機回歸）**。
* **已查證 6 大根因**：
  1. **`:ime` 主執行緒同步阻塞 IPC 撞上 `:offline_ai` 搶鎖**：[IVoiceService.aidl](../android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/IVoiceService.aidl) 的 `startSession()`、`finishSession()`、`killAudioSession()` 皆為同步呼叫，[VoiceSessionController.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceSessionController.kt) 於 `:ime` 主 UI 執行緒直接呼叫，正好撞上 [OfflineVoiceService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt) 與 [PcmAudioCapturer.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/PcmAudioCapturer.kt) 抱持 `sessionLock` 執行 `AudioRecord` + NS/AEC/AGC 初始化與停止，以及 `killAudioSession()` 內同步等待 `vadLock`，在播片路由切換期間直接卡死 `:ime` 主執行緒。
  2. **透明跳板搶焦點攔截觸控 ＋ Latch 覆寫死等 `1.2 秒`**：[VoiceTrampolineActivity.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/VoiceTrampolineActivity.kt)（`Theme.Translucent.NoTitleBar`）在背景升 FGS 失敗時會短暫搶走頂層焦點攔截全螢幕觸控；且單一 `fgsPromoteLatch` 被連開覆寫會使前一任務在 `await(1_200L)` 白白卡死單線程 `captureWorker` 1.2 秒。
  3. **`decodeWorker` 堆積已作廢的 Whisper ONNX 解碼吃光 CPU**：播片聲音持續觸發 `hasAudioActivity`，導致連開關累積多筆未先檢查 `isSessionKilled(sessionNonce)` 的解碼任務；`:offline_ai` 仍按序以 `numThreads = 3`（[VoiceModelStore.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/VoiceModelStore.kt)）空跑硬算數秒，直到全數消化完才恢復正常。
  4. **無連點冷卻 ＋ 視窗震盪與主執行緒 `trimMemory`**：`toggleVoice()` 缺少短冷卻保護，造成狀態機震盪、IME 視窗高度反覆跳動迫使 YouTube 連續重新 layout，且 `onTrimMemoryAfterVoiceStop()` 於主執行緒同步呼叫 `engine?.trimMemory(1)`。
  5. **關閉語音即自我清除引擎快取，造成「之後打字第一下卡頓」（深度檢測補充）**：`killSession()` → `onTrimMemoryAfterVoiceStop()` → `engine?.trimMemory(1)` 對應 [keyboard_wander_engine.cpp](../core-engine/src/keyboard_wander_engine.cpp) 的 `trimMemory(level >= 1)`，會執行 `opencc_.unload()`（銷毀 OpenCC `SimpleConverter`）並 `swap` 釋放整個 `char_readings_` 注音索引；下一次按鍵經 `maybeConvertOutput()`（組字顯示／上屏路徑，OpenCC 模式非 OFF 時每鍵呼叫）在 **`:ime` 主執行緒** 重新 `ensureLoaded()` 載入 OpenCC 字典（[opencc_bridge.hpp](../core-engine/src/opencc_bridge.hpp) 註記最多 34 次檔案開啟＋解析），手寫選字顯示注音時亦須重新掃描整份 mmap `data.txt` 重建索引。此項**與是否播片無關、每次關閉語音必發生**。
  6. **模型常駐與 CPU 飽和延長「累格」尾段**：`IDLE_TTL_MS = 90_000L` 使 Whisper／Zipformer 辨識器於關閉後仍常駐 `:offline_ai` 約 90 秒才 `releaseAll()`，與 YouTube 同時常駐造成記憶體壓力、`mmap` 字典頁面被逐出後需重新換頁；加上作廢解碼以 `numThreads = 3` 連同影片解碼吃滿 CPU 觸發熱節流，兩者皆會讓輕微累格延續數秒至數十秒。
* **平靜狀態（未播片、單次開關）是否發生**：**會，但較短、較不易察覺** — 根因 1（主執行緒同步 IPC，僅 `AudioRecord` 初始化／停止數十毫秒）、根因 3（有說話即產生尾段解碼）、根因 5（每次關閉必清除快取）皆為結構性問題；播片只是把 `AudioRecord`／AEC 路由切換拉長至數百毫秒以上、讓 `hasAudioActivity` 恆真使解碼堆積，並提高 FGS 升級失敗走跳板的機率。
* **已落地 6 項修復清單與實作紀錄**：
  1. 將 `VoiceSessionController` 呼叫 `getProtocolVersion`／`startSession`／`finishSession`／`killAudioSession`／`interruptCurrentUtterance`／`prewarm` 移至單線程 FIFO `VoiceServiceTransport.runIpc` 並以 `prewarmConn` 分離預熱升級、`IHandwritingService.releaseModel()`／`ITranslateService.releaseTranslators()` 改為 `oneway`、`KeyboardWanderPrefs` 分離 `prefsLock` 與 `metricsLock`，且 `onStartInputView()` 改於 `ioExecutor` 背景檢查模型就緒與調整旗標；同時將 `PcmAudioCapturer.startRecording()`（移除強制 AEC/AGC）與 `stopSignalWorker` 移出 `sessionLock`，並移除 `killAudioSession()` 同步 `modelStore.resetVad()`。
  2. 在 `OfflineVoiceService` 所有 5 處解碼任務改以 `CancellableDecodeTask`（佇列上限 `2` 筆＋背景執行緒優先權＋`VoiceModelStore` `numThreads = 2`），於 `run()` 第一行先檢查 `isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce`，並於 `killAudioSession()`／`startSession()`／`onDestroy()` 即時移除作廢佇列任務並強制 `NativePcmWipe.scrub()` 歸零。
  3. 為 `VoiceTrampolineActivity` 補上 `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` 與 `1x1` 視窗，並建立 `releaseFgsPromoteLatchLocked()` 確保覆寫／`killAudioSession()`／`onDestroy()` 立即 `countDown()` 不造成 `1.2s` 死等。
  4. 於 `VoiceSessionController.toggleVoice()` 加入 `TOGGLE_DEBOUNCE_MS = 350 ms` 防連點冷卻（顯式切換引擎仍即時生效）。
  5. 移除 `onTrimMemoryAfterVoiceStop()`、`onFinishInputView()` 與 `closeHandwritingPad()` 中的 `engine?.trimMemory(1)`，僅保留系統 `onTrimMemory(level >= TRIM_MEMORY_BACKGROUND)` 觸發之快取修剪。
  6. 將 `OfflineVoiceService.IDLE_TTL_MS` 縮短為 `45_000L`（`:ime` `idleUnbindRunnable` 為 `50_000L`），並於 `:ime` 與 `:offline_ai` 實作 `onTrimMemory(level >= TRIM_MEMORY_RUNNING_LOW)` 提前釋放閒置模型／服務繫結。
* **異動檔案與實機回歸項目**：[IHandwritingService.aidl](../android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/IHandwritingService.aidl)、[ITranslateService.aidl](../android-app/ipc-contract/src/main/aidl/com/keyboardwander/ipc/ITranslateService.aidl)、[KeyboardWanderPrefs.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt)、[VoiceSessionController.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceSessionController.kt)、[KeyboardWanderImeService.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt)、[VoiceTrampolineActivity.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/VoiceTrampolineActivity.kt)、[PcmAudioCapturer.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/PcmAudioCapturer.kt)、[VoiceModelStore.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/VoiceModelStore.kt)、[OfflineVoiceService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt)、[VoiceSessionControllerTest.kt](../android-app/ime/src/test/java/com/keyboardwander/ime/VoiceSessionControllerTest.kt)、[KeyboardWanderIpcUnitTest.kt](../android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/KeyboardWanderIpcUnitTest.kt)。實機回歸仍須補測「邊播 YouTube 連續長壓 `,` 開關 10 次以上，零觸控凍結與延遲」，以及「關閉語音後立即打字 10 鍵，首鍵無卡頓」。

### 8.5 `v1.4.2 (59)`：語音偶發停頓／換色系後無法收音／動態波紋失效根治 ＋ 官網聯絡入口（A+B）＋ 海鹽薄荷視覺翻新

* **觸發情境與現象**：
  1. 收音動態波紋偶爾完全不動或無起伏；
  2. 語音辨識偶發停頓不收音，過一會才恢復；
  3. 進入設定替換色系並返回後，突然完全無法收音／辨識，過約 45 秒才恢復。
* **根因與已落地修復**：
  1. **動態波紋失效**：[VoiceBarView.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceBarView.kt) 移除受系統動畫縮放影響的 `ValueAnimator`，改用 `postOnAnimation` vsync 迴圈並於 `updateLevel`、`onVisibilityChanged`、`onWindowVisibilityChanged`、`notifyTranscriptActivity()` 主動喚醒；[VoiceAudioMeter.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/VoiceAudioMeter.kt) 新增 `WAVE_QUIET_FLOOR_LEVEL = 14` 與自適應環境底噪 `computeAdaptiveSystemRmsLevel()`，搭配 `computeTargetLevel` 保證發聲時穩定高於 `0.16f` 死區，靜音時保持平穩細線。
  2. **語音辨識停頓／假死**：[GoogleSystemSpeechBridge.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/GoogleSystemSpeechBridge.kt) 新增 `readyWatchdog`（`2.2s`）、語句停滯偵測（`4.5s`）、`recoverRecognizer()` 重建實例（避免緊密重用壞掉的 `SpeechRecognizer`）、`onPartialResults` 同步脈衝波紋與 `120–140ms` 重啟退避；[VoiceSessionController.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceSessionController.kt) 補上 `startTimeoutRunnable`（Google `6s`／離線 `12s` 自動重綁重試）、`onAudioLevel` 推進 `STATE_LOADING → STATE_LISTENING`、`isBinderAlive` 檢查與 `killSession` 重設 debounce。
  3. **替換色系後無法收音**：[KeyboardWanderImeService.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 將 `sessionNonceGen` 改以 `SystemClock.elapsedRealtime() shl 16` 起跳避免跨 `:ime` 重建序號歸零；[OfflineVoiceService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt) 偵測 `callerPid` 變更或 `onUnbind()` 空閒時重置 `killedUpToNonce`、`killAudioSession` 改傳 `maxNonceToStop = killMark` 避免誤殺新會話，並於 Google 系統語音補上 best-effort `FOREGROUND_SERVICE_TYPE_MICROPHONE` 升級與離線跳板逾時重試；[SettingsActivity.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsActivity.kt) 於 `onStop()` 透過 [SettingsDownloadCoordinator.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsDownloadCoordinator.kt) 卸載閒置 ML Kit 服務繫結。
  4. **官網與問題回報入口（A+B）**：[ManifestUpdater.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ManifestUpdater.kt) 新增官方網址／聯絡／隱私／條款常數；[SettingsActivity.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsActivity.kt) 於「操作教學」分頁底部新增「官方網站 ＆ 問題回報」卡片（「贊助」分頁維持 0 外部連結）；[ZeroPiiDebugSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ZeroPiiDebugSection.kt) 診斷報告主按鈕改為「複製並開官網回報」，保留次要 GitHub Issues 連結。
  5. **海鹽薄荷商店圖與官網**：[render_store_assets.mjs](../scripts/render_store_assets.mjs) 產出全淺色海鹽薄荷置頂圖（`1024×500`）與 7 張截圖（`1080×1920`），[web-site/](../web-site/index.html) 同步改版為海鹽薄荷淺色預設＋深海靜青深色切換與可點擊放大之截圖展示區。
  6. **Code Review 補強修復**：啟動逾時重綁改配全新單調 `retryNonce` 並先 `killAudioSession`（[VoiceSessionController.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceSessionController.kt)、[OfflineVoiceService.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt) `prev >= sessionNonce` 拒絕重複序號）；[VoiceAudioMeter.kt](../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/VoiceAudioMeter.kt) 新增 `computeAdaptivePcmLevel()` 實際套用於 Whisper／Zipformer 迴圈壓平室內底噪；[GoogleSystemSpeechBridge.kt](../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/GoogleSystemSpeechBridge.kt) 防止低能量 `onRmsChanged` 誤取消雙看門狗、補齊 `onEndOfSpeech` 後卡頓重啟與語句間靜音期波紋回落；[KeyboardWanderImeService.kt](../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 讓翻譯模式同步驅動波紋脈衝；設定頁抽出 [OfficialLinksSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/OfficialLinksSection.kt)（`/privacy`、`/terms` 乾淨網址）並將 [ZeroPiiDebugSection.kt](../android-app/app-settings/src/main/java/com/keyboardwander/settings/ZeroPiiDebugSection.kt) 全部彈窗／Toast 納入 `SettingsFeedbackGuard` 且修正 `busy` 競態與 `ScrollView` 量測上限。

---

## 第九章：新功能／修 Bug 提交前強制檢查清單與完整驗證指令

### 9.1 依異動範圍分類核對表

* **異動 `core-engine/`（C++20 核心）**：
  * [ ] 零 `GPL`/`LGPL`/`NC`/`CC BY-ND` 依賴或詞庫；零 `socket`/`connect`/`SSL_`/`curl_` 符號。
  * [ ] 若修改 `keyboard_wander_core.h` 公開結構體或事件列舉，已遞增 `FK_ABI_VERSION` 並更新 `:core-ffi` 斷言。
  * [ ] 已重跑 WSL PC Gate 1–4，確認字準率無退化且 `p99 < 300 µs`、詞庫 0 KB 髒頁。
* **異動 `:ipc-contract`（契約／加密資料庫）**：
  * [ ] 新增跨行程欄位時已升級 `CURRENT_SCHEMA_VERSION`、補寫 `fromProperties()` 遷移與 `KeyboardWanderIpcUnitTest`；純設定頁 UI 記憶放在 `SettingsUiStore`。
  * [ ] 所有 CE 存取保留 `isUserUnlocked` 檢查；`SQLCipher` PRAGMA 回傳列維持 `rawQuery()`。
  * [ ] **嚴禁在任何 Kotlin `Regex` / `Pattern` 使用 OpenJDK 專屬的 `(?U)`（`UNICODE_CHARACTER_CLASS`）或反斜線逸出非 ASCII 字元**：Android ART 的 ICU4C 引擎不支援 `(?U)`，會於 `<clinit>` 引發 `ExceptionInInitializerError` → `NoClassDefFoundError`（桌面 JVM 單元測試無法攔截，須靠純 Kotlin 字元迴圈與 ICU 守門測試防範）。
* **異動 `:ime`（鍵盤本體）**：
  * [ ] 嚴格零網路、零 Compose、零 ML Kit、零 Billing、零 AdMob、零 `SpeechRecognizer`、零介面功能 Emoji。
  * [ ] 模式切換（中文／英文／符號／快捷／剪貼）已清理組字／筆畫／滑打狀態；密碼框與金融 App 裝甲態隱藏語音、禁開 Emoji 並凍結學習。
  * [ ] `CandidateBarView` 子 View 保持 `WRAP_CONTENT`；`KeyHitResolver` 不縮小視覺按鍵；視窗邊距納入 `displayCutout()`；`onDestroy()` 完整釋放資源。
* **異動 `:offline_ai`（語音／手寫／翻譯）**：
  * [ ] 所有服務與 WorkManager 元件釘死 `android:process=":offline_ai"`、`directBootAware="false"`，且移除 Clearcut `datatransport`。
  * [ ] 新增任何反射類、Room/WorkManager 類或 JNI 類，已於 `offline_ai/consumer-rules.pro` 顯式保留建構子（`public <init>(...)`）。
  * [ ] 下載期間不被 `idleShutdown` 誤殺；語音手動停錄（`4`）與靜默超時（`5`）分明，上屏即 `NativePcmWipe` 清零。
* **異動 `:app-settings`（主設定中心）**：
  * [ ] 只用 `KeyboardWanderPrefs.updateAtomic()`，絕不整檔呼叫 `save()`。
  * [ ] Toast／彈窗／鎖鈕走 `SettingsFeedbackGuard`；程式化設值不觸發重入；切 Google 語音不隱藏離線下載卡。
  * [ ] Billing 9.2.1 回調具 `destroyed/isFinishing/isDestroyed` 與去重護欄；無外部付款連結。
* **異動授權文件或 `admin-console/` / `web-site/`**：
  * [ ] 三處 `THIRD-PARTY-NOTICES.txt` 完全同步；`wrangler.toml` 僅綁定專屬子網域且 `.txt` 標頭含 `charset=utf-8`。

### 9.2 必跑自動化指令集

1. **Android JVM 全部 5 模組單元測試**（於 `android-app/` 執行）：
   ```powershell
   .\gradlew.bat :ipc-contract:testDebugUnitTest :multilingual:testDebugUnitTest :pixel-board:testDebugUnitTest :app-settings:testDebugUnitTest :ime:testDebugUnitTest
   ```
2. **Debug 建置 ＋ Gate 4 隔離門禁**：
   ```powershell
   .\gradlew.bat :app:verifyStage0Isolation
   ```
3. **正式 Minified Release AAB ＋ R8 混淆 ＋ Gate 4 全套驗證**（`bundleRelease` 已自動串接 `verifyReleaseArtifactsIsolation`，不重複建置 APK）：
   ```powershell
   .\gradlew.bat :app:bundleRelease
   ```
4. **C++ 核心引擎 4 大門禁（WSL / Linux 環境於專案根目錄執行）**：
   ```bash
   bash core-engine/tests/run_pc_gates.sh
   ```
5. **實機 RAM 與 0-bytes 網路流量稽核（連接實機後執行）**：
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/verify_device_gates.ps1
   ```

### 9.3 Minified Release 實機必跑冒煙 8 情境

1. **核心打字**：大千 41 鍵整句與首碼簡拼（`ㄋㄕㄅㄕ`）、聲韻母按反容錯（`ㄜㄓˋ→這`、`ㄠㄏˇ→好`）、長句分段改詞（`[◄]/[►]` 與浮動注音條點選音節切換段落且不清空整句）、首碼注音上下文關聯（前打 `台北` 再按 `ㄏ` 出 `火車站`，並驗證密碼框／離線裝甲嚴格不讀寫前文）、全拼／雙拼、中英滑打與 OpenCC 一鍵繁簡，確認候選膠囊寬度正常縮放且無掉幀。
2. **手勢與防誤觸**：空白鍵滑游標、退格左滑整詞刪、`[123]` 八方向十字盲撥、高速連續注音與英文打字確認光學字心／分排補償／大千鄰鍵重力與左下角 `[中/En]` 無誤觸。
3. **密碼框與金融裝甲**：切換密碼框（確認頂部數字列彈出、語音按鈕隱藏、PIN 框禁開 Emoji）與金融 App（確認不學新詞）。
4. **離線語音生命週期**：驗證翻譯鍵旁語音入口、10 色高對比膠囊、靜默超時自動關閉（不因切回打字重設）與手動停錄（不誤報無語音提示）。
5. **下載與螢幕旋轉**：下載語音／翻譯模型途中旋轉螢幕，驗證進度與按鈕狀態保留且不堆疊彈窗。
6. **Release 版 ML Kit 實測**：於 **Minified Release** 安裝檔測試手寫（含注音標註）與 10 國翻譯，確認無 R8 缺建構子或 WorkManager 行程錯誤。
7. **Google Play Billing 9.2.1 內購**：點開第 4 分頁 `贊助`，驗證三檔 SKU 價格顯示、結帳喚起及退出無資源洩漏。
8. **加密備份與還原**：匯出 `.keyboardwanderbak` 並還原，確認 `基本` 與 `進階` 雙分頁即時同步且 `recentEmojisCsv` 未被覆寫。
