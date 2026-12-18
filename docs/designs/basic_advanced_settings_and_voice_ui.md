# Keyboard-Wander 基本／進階設定分層重構與鍵盤語音高可視改進（Basic vs. Advanced Settings & Voice Capsule UI）

* **Author:** luke
* **Status:** Approved for Implementation
* **Date:** 2026-12-17

--------------------------------------------------------------------------------

## Overview

本設計文件定義 Keyboard-Wander Android 主程式設定中心（`:app-settings`，與實體斷網的 `:ime` 鍵盤二進位完全隔離）的資訊架構與工程重構方案，並同步涵蓋 `:ime` 鍵盤頂部工具列語音入口與收音狀態可視化改進。

現行設定中心由 4 個頂層分頁組成（`一般設定`、`十字快捷`、`操作教學`、`$ 贊助`），其中 50 餘項設定全集中在 3,877 行的 [SettingsActivity.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsActivity.kt)。本方案將頂層導覽重組為 **`基本` ｜ `進階` ｜ `操作教學` ｜ `贊助`**（原 `十字快捷` 改為折疊分類歸入 `進階` 頁，並移除重複贊助區塊）；`基本` 頁提供 6 張白話視覺卡片（本機設定 4 張 ＋ 選用離線 AI 資源包 2 張）與頁內隨手試打輸入條。鍵盤端（`:ime`）將既有語音按鈕移至翻譯鍵正右側並於預設開啟，將收音條右側波紋按鈕改為 4 色自選高對比亮底加寬膠囊（配 5 條純白等化器聲波），並在靜默達設定秒數後自動停止收音與收起語音條。

所有跨進程偏好維持單一真相來源 [KeyboardWanderPrefs.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt)（升級至 `schemaVersion = 10` 以承載 `:ime` 必讀之 `showToolbarVoiceIcon` 新預設與 `voiceCapsuleColor`，封包備份格式 `KeyboardWanderBackupCodec.SCHEMA_VERSION` 維持 `1`）；純設定頁 UI 記憶獨立存放於 `:app-settings` 私有 `SharedPreferences`，不污染 `:ime` 跨進程契約。

## The Problem

現行設定中心與鍵盤語音介面存在四類具體工程與體驗缺陷：

1. **新手上手路徑冗長且入口冗餘**：首次安裝用戶打開設定即面對 9 個高密度折疊分類與 50 餘項技術術語開關（如 `OpenCC`、`SQLCipher`、`Zipformer`、`BLAKE3`），缺乏快速挑選色系、高度、大字體與一鍵下載常用語音／翻譯包的入口；「贊助」同時重複出現在頂層 `$ 贊助` 分頁（美元符號易引發付費牆誤解）與 `一般設定` 底部；調整完外觀或尺寸後首頁沒有隨手可測的輸入框。
2. **簡化介面與進階細調衝突**：當用戶於進階設定調整非預設值（例如字體 `112% / 26sp`、雙擎混合語音 `VOICE_HYBRID`、僅開中文聯想而關閉英文建議、或關閉整條候選列／工具列主開關）後回到基本頁，若缺乏明確的投影規則與單步復原機制，容易造成無預警覆寫、無效開關或頻繁中斷操作的確認視窗。
3. **既有程式碼存在資料覆寫、快取碰撞、下載競態與語音防忘關缺口**：
   * 未使用的 [VisualKeyboardResizeCard.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/VisualKeyboardResizeCard.kt) 硬鎖 `80..130%`／`0..80 dp`，會截斷進階支援的 `75..140%`／`0..160 dp` 尺寸；既有的真鍵盤四邊拖拉函式 `launchLiveKeyboardResize()` 則因依賴預設收合（`View.GONE`）的 `sandboxNormalInput` 取得焦點而無法在其他分頁呼叫。
   * `SettingsActivity.updatePrefs()` 呼叫整檔覆蓋 `KeyboardWanderPrefs.save()`，會靜默覆寫 `:ime` 透過 `updateAtomic()` 寫入的常用 Emoji、手寫自適應速度與真鍵盤尺寸；`fileStamp()` 僅比對毫秒／秒級 `lastModified()` 與檔案長度，同秒等長寫入會命中過期快取。
   * 既有 2 處垂直 `RadioGroup` 程式化設值會反向觸發監聽器副作用（自動彈下載或語音對話框）；備份還原 `onRestoredCallback` 與 `onResume()` 未刷新進階控制項；`VoiceModelDownloader` 僅有單一監聽槽位；翻譯與手寫皆存在「詢問 `POST_NOTIFICATIONS` 卻丟棄 `allowBackground` 參數」的無效呼叫；`:app-settings` 模組目前無任何單元測試依賴。
   * 鍵盤端 `TopToolbarView` 在未下載離線語音包時將語音鍵設為 `View.GONE` 且未在密碼框／離線裝甲（偵測密碼、OTP、信用卡或金融銀行 App 時凍結詞頻學習與停用麥克風之保護態）隱藏語音鍵；`VoiceBarView` 底色與鍵盤同色、僅在偵測到人聲時高亮 `36dp` 小圓鈕；`OfflineVoiceService` 對手動停錄與靜默超時同發 `state == 4`，且手動打字觸發 `interruptCurrentUtterance()` 與 Google 語音重啟 `onReadyForSpeech()` 皆會重設靜默計時器，導致切回打字時靜默自動關閉永遠不觸發；`TopToolbarView.showStatus()` 缺乏自動清除計時器，呼叫後會鎖死 `toolbarAutoCollapse`。
4. **跨模組與未來 iOS 演進邊界**：設定頁投影邏輯不應編譯進實體斷網的 `:ime` 二進位；同時需維持精簡的資訊架構，讓未來第二階段（Stage 2）開發原生 iOS SwiftUI 設定頁時能直接對齊核心體驗並遵守 App Store 規範。

## Goals

* **60 秒內完成本機設定（不含離線模型下載時間）**：新用戶於 `基本` 頁即可完成啟用導引、中文輸入方式、精選色系、3 檔高度／3 檔字體或真鍵盤四邊拖拉、常用體驗開關，並於頁頂隨手試打輸入條立即驗證，無須切換至其他 App；同時於下半部提供選用離線語音、手寫與四語翻譯一鍵下載。
* **單一真相來源、嚴格模組隔離與最小 Schema 升級（v9 → v10）**：`KeyboardWanderPrefs`（存於 Direct Boot 可讀之 Device Encrypted `DE` 儲存區，支援 Android 開機解鎖前 `BFU` 安全打字）升版至 `schemaVersion = 10`，僅納入 `:ime` 真實消費的 `showToolbarVoiceIcon` 新預設與 `voiceCapsuleColor (1..4)`；純設定頁 UI 記憶（`last_primary_tab`、`preferred_offline_voice_mode`）存於 Credential Encrypted `CE` 區之 `:app-settings` 私有 `SharedPreferences`；`BasicSettingsProjection` 置於 `:app-settings`（零 `android.*` 依賴）避免編譯進 `:ime`；維持 `KeyboardWanderBackupCodec.SCHEMA_VERSION = 1` 並通過既有的 `./gradlew :app:verifyStage0Isolation`（Gate 4A Manifest 權限隔離、Gate 4B 依賴隔離、Gate 4C1 Bytecode 禁網與禁廣告／IAP 符號掃描、Gate 4C2/4C3 原生函式庫檢查）。
* **基本與進階無彈窗非破壞同步**：基本頁不出現覆寫確認對話框；任何覆寫進階自訂值或恢復隱藏主開關的操作皆立即生效，並透過原生底部 5 秒 `[復原]` 橫條提供單步欄位級還原；雙分頁與 `.keyboardwanderbak` 備份還原即時同步且不觸發監聽器重入迴圈。
* **鍵盤語音入口與收音高可視防忘關**：`:ime` 頂部工具列翻譯鍵 `[a文]` 正右側常駐既有樣式語音按鈕 `[🎤]`（未下載離線語音包時以半透明顯示並點擊引導下載，密碼框與離線裝甲自動隱藏）；`VoiceBarView` 維持鍵盤原主題底色，僅右側升級為 `68dp × 30dp` 4 色自選高對比膠囊（全數通過 WCAG 2.1 非文字元件 `>= 3.0:1` 對 `#FFFFFF` 標準，收音期間恆亮並繪製 5 條純白等化器聲波＋內縮脈動光暈）；切回手動打字或無開口達 `voiceSilenceTimeoutSec` 秒時確實自動停止收音、釋放麥克風並自動收起語音條，且不誤判用戶主動點停。
* **消除既有工程缺陷並建立自動化測試**：改用 `updateAtomic` Delta 寫入、單軌 JDK `Files.readAttributes` `fileStamp`、移除 `VisualKeyboardResizeCard.kt`、修正手寫／翻譯下載狀態機與無效通知權限詢問、修正 4 個 `:ime` Deep-Link 路由，並補齊 `:ipc-contract` 與 `:app-settings` 純 JVM 單元測試。

## Non-Goals

* **本階段不實作 Stage 2 iOS Swift 設定介面，亦不預建跨平台 JSON 測試 DSL 或多欄位平台能力抽象框架**（僅於 `Future Improvements` 紀錄 iOS 對齊要點，待 Stage 2 開工再依 SwiftUI 實際結構實作）。
* **不修改 `:ime` 核心組字、容錯與預測演算法**（不動 `McBopomofoCore`、`librime`、`OpenCC`、`SymSpell`）。
* **不新增第二套跨進程設定檔、不升級 `KeyboardWanderBackupCodec`（維持 `v1`），亦不修改 `ITranslateService.aidl` 或 `IHandwritingCallback.aidl`**。
* **不變更既有商業與隱私邊界**：`:ime` 維持零網路權限與零廣告／IAP／遙測 SDK；設定頁維持官方 Consumable IAP，嚴禁外部收款連結與雲端設定同步。

## Open Questions

無。

## Critical User Journeys (CUJs)

### CUJ 1: 新用戶 60 秒內完成本機基本設定並即時試打

* **Given**: 用戶首次安裝並開啟 Keyboard-Wander，尚未啟用系統鍵盤，所有偏好皆為 `schemaVersion = 10` 預設值。
* **When**: 用戶依序完成頂部 3 步驟啟用導引，於 `基本` 頁點選精選主題、點選「大字」與「偏高」（或點擊「開啟真實鍵盤拖拉高度與位置」於底部直接拖拉），再點擊頁頂的「隨手試打輸入條」。
* **Then**: 完成 3/3 後精靈自動收折為單行綠色狀態列；真實鍵盤於頁內即時彈出並反映新主題、字體與高度／底距；`KeyboardWanderPrefs` 以 `updateAtomic` 寫入且 `:ime` 讀取不命中過期快取。

### CUJ 2: 選用離線語音、手寫與四語翻譯包下載與雙源切換

* **Given**: 用戶位於 `基本` 頁下半部「選用離線 AI 資源包」區，初始未下載任何語音、手寫或翻譯模型，裝置已安裝 Google 語音辨識服務。
* **When**: 用戶點擊 `即時串流版 (~190 MB)` 下載並自動啟用，接著切換上方語音開關至 `Google 語音`，稍後切回 `離線語音`；再點擊「一鍵下載常用四語（中・英・日・韓）」且其中 2 語已事先安裝（下載途中旋轉螢幕）。
* **Then**: 語音下載完強制切回該離線引擎並更新 `fk_settings_ui.preferred_offline_voice_mode`；切至 `Google 語音` 前先驗證 `isSpeechServiceReady()`，下方離線雙包區降飽和提示非使用中但仍可點擊下載（無死鎖）；切回 `離線語音` 自動恢復先前的 `即時串流版`；翻譯包自動略過已裝 2 語、經可用空間檢查後只下載剩餘 2 語，旋轉螢幕不中斷排程，切換至 `進階` 頁時下載進度與已安裝狀態即時同步。

### CUJ 3: 進階細調後返回基本頁操作（無彈窗單步復原）

* **Given**: 用戶先至 `進階` 頁將字體微調為 `112% / 26sp`、啟用 `VOICE_HYBRID` 雙擎混合語音、關閉 `englishSuggestionsEnabled` 而保留 `zhNextWordPredictions = true`，並關閉 `showTopToolbar = false`。
* **When**: 用戶切回 `基本` 頁，分別：(1) 點擊字體「大字」按鈕；(2) 操作顯示 `進階自訂（僅開中文）` 徽章的「智慧聯想與拼字建議」開關；(3) 開啟顯示 `進階已隱藏工具列` 徽章的「頂部工具列自動收合」。
* **Then**: 全程不跳出阻塞性確認對話框。(1) 字體立即切換為 `115% / 24sp` 並於頁底浮現 5 秒 `[復原]` 橫條，點擊即還原 `112% / 26sp`（不動 `recentEmojisCsv` 等無關欄位）；(2) 關閉或開啟智慧聯想立即生效並附 5 秒 `[復原]` 還原原本「僅開中文」組合；(3) 開啟工具列自動收合時同步恢復 `showTopToolbar = true` 並附 5 秒 `[復原]`；切回 `進階` 頁所有控制項即時同步且無監聽器重入。

### CUJ 4: `:ime` 跨進程 Deep-Link、備份還原與雙分頁同步

* **Given**: 用戶於其他 App 打字時，在鍵盤觸發翻譯缺語言包（泰文 `th`）、裝甲剪貼簿（本機記憶體 15 分鐘自動焚毀且自動略過敏感項目之加密剪貼簿）管理、或手寫／語音未下載提示；或於 `進階` 頁匯入舊版 v9 `.keyboardwanderbak` 加密備份檔。
* **When**: `SettingsActivity` 收到 `EXTRA_SCROLL_TO_CLIPBOARD`、附帶 `missing_translate_langs=["th"]` 的 `EXTRA_SCROLL_TO_TRANSLATE`、或 `EXTRA_SCROLL_TO_HANDWRITING`，或完成 `.keyboardwanderbak` 還原。
* **Then**: 剪貼簿與非中英日韓語言翻譯路由至 `進階 (Tab 1)` 對應分類並自動展開捲動，手寫缺包直接同步路由至 `基本 (Tab 0)` 卡 5（旋轉螢幕不重複跳轉，且不覆寫 `last_primary_tab`）；匯入備份後雙分頁即時刷新，`recentEmojisCsv` 不會因後續設定變更遭整檔覆蓋。

### CUJ 5: 贊助單一入口與合規邊界驗證

* **Given**: 用戶依序檢視 `基本`、`進階`、`操作教學` 與 `贊助` 四個頂層分頁。
* **When**: 檢查導覽列、所有卡片與建置隔離門禁結果。
* **Then**: 僅頂層第 4 分頁 `贊助`（移除 `$` 符號、維持暖金色高對比）承載單一 `SupportAndSponsorSection` 實例，`基本` 與 `進階` 分頁皆無重複贊助卡片，頁面不含外部付款連結；`./gradlew :app:verifyStage0Isolation` 全數通過。

### CUJ 6: 工具列翻譯鍵旁快速啟用收音、高對比膠囊識別與無聲自動關閉

* **Given**: 用戶首次安裝或由 v9 升級至 v10 後，在非密碼、非金融 App 開啟鍵盤（`showToolbarVoiceIcon = true`，`voiceCapsuleColor = 1` 警示紅，`voiceSilenceTimeoutSec = 8`），且工具列已展開（或已關閉「工具列自動收合」）。
* **When**: 用戶點擊工具列翻譯鍵 `[a文]` 正右側的既有樣式語音按鈕 `[🎤]` 啟動收音（若尚未下載離線包則點出鍵盤內引導面板），收音期間展開鍵盤切回手動打字（`voiceTempShowKeyboard = true`）並持續打字或靜置 8 秒不開口說話；另於進階頁切換 `voiceCapsuleColor` 四色，以及手動點擊膠囊結束收音。
* **Then**: 頂部 `VoiceBarView` 維持鍵盤原主題底色，僅右側呈現 `68dp × 30dp` 亮底膠囊（4 色對純白 `#FFFFFF` 5 條等化器聲波皆達 WCAG `>= 3.0:1`，整個收音態恆亮不因靜音轉灰）；持續手動打字不重設靜默計時，8 秒無人聲後自動完成組字、停止錄音、將 `voiceState` 歸 `0` 收起語音條回復工具列，並於工具列顯示 2 秒後自動消失的「無語音輸入，已自動關閉收音」提示；手動點擊膠囊停止則觸發 `PAUSED_MANUAL` 絕不誤報無語音提示；切進密碼框或離線裝甲時 `[🎤]` 自動隱藏。

--------------------------------------------------------------------------------

## Technical Plan (Architecture)

### 1. 系統邊界與模組拓撲

設計嚴格維持 `:ime` 實體斷網與依賴隔離：純設定頁投影邏輯歸屬 `:app-settings`（不編譯進 `:ime`），`:ipc-contract` 僅存放跨進程真正共享的設定契約、主題目錄與 Intent Extra 鍵名。

```mermaid
flowchart TD
    subgraph IPC[":ipc-contract (跨進程共享契約 · 零網路 · Direct Boot DE 安全)"]
        PREFS["KeyboardWanderPrefs (schema v10 + updateAtomic + Files.readAttributes FileStamp)"]
        THEME["ThemeCatalog (新增 FEATURED_THEME_IDS · 複用既有 findById)"]
        EXTRAS["SettingsIntentExtras (5 個共用 EXTRA_* 常數)"]
    end

    subgraph IME[":ime (實體斷網鍵盤進程)"]
        IMESVC["KeyboardWanderImeService (讀寫 prefs 原子欄位 · 處理 state 4/5 · 帶 EXTRA_MISSING_LANGS)"]
        TOOLBAR["TopToolbarView (翻譯鍵右側語音鈕 · 裝甲隱藏 · 2s 自動清除 showStatus)"]
        VBAR["VoiceBarView / VoiceWaveCapsuleView (68×30dp 4 色高對比恆亮膠囊 ＋ 5 條白波)"]
        IMESVC --> TOOLBAR
        IMESVC --> VBAR
    end

    subgraph OFFLINE[":offline_ai (獨立本機 AI 進程)"]
        VOICESVC["OfflineVoiceService (拆分 state 4 手動 / 5 靜默超時 · 不因打字或重啟重設靜默基準)"]
        HWSVC["OfflineHandwritingService (downloading 旗標停用 idleShutdown 並跳過誤覆寫)"]
        TXSVC["OfflineTranslateService (維持既有序列下載 · 零 AIDL 變更)"]
    end

    subgraph APP[":app-settings (主程式設定進程)"]
        ACT["SettingsActivity (薄殼：4 分頁 / Lazy Inflation / 單筆 PendingUndo 橫條 / Manifest configChanges)"]
        PROJ["BasicSettingsProjection (純 Kotlin 0 android.* · 含 revertPrefs)"]
        UISTORE["SettingsUiStore (CE SharedPreferences: fk_settings_ui)"]
        COORD["SettingsDownloadCoordinator (單一 Voice/HW/TX 觀察者 ＋ 純 Kotlin Gateway 介面)"]
        VMD["VoiceModelDownloader (補 isCancelling 與通知 EXTRA_SCROLL_TO_VOICE)"]
        BASIC["BasicSettingsSection (頂部啟用與試打條 ＋ 本機 4 卡 ＋ 選用離線包 2 卡)"]
        ADV["AdvancedSettingsSection (3 語意群組容器 → 9 分類獨立 Section 含十字快捷)"]
    end

    IMESVC <-->|"DE 原子檔鎖"| PREFS
    IMESVC --> EXTRAS
    IMESVC <-->|"AIDL state 4 / 5"| VOICESVC
    ACT --> PROJ
    ACT --> UISTORE
    ACT --> COORD
    ACT --> EXTRAS
    PROJ --> PREFS
    COORD --> VMD
    COORD <-->|"AIDL"| HWSVC
    COORD <-->|"AIDL"| TXSVC
    ACT -->|"可見頁渲染 / 切頁同步"| BASIC
    ACT -->|"Lazy Inflate"| ADV
```

---

### 2. 資料儲存分層與 Schema v9 → v10 遷移契約

| 儲存載體 | 位置與作用域 | 讀寫規則與相容性 |
| :--- | :--- | :--- |
| **`KeyboardWanderPrefs`** | Device Encrypted (`DE`) 儲存區 `fk_prefs.properties`（供 `:ime` 於開機未解鎖 `BFU` 狀態安全讀取，並納入 `.keyboardwanderbak` 備份） | • 升級 `CURRENT_SCHEMA_VERSION = 10`，**維持 `KeyboardWanderBackupCodec.SCHEMA_VERSION = 1` 不變**（舊版匯入自動忽略未知鍵）。<br>• 僅包含 `:ime` 真實消費的兩項變更：① `showToolbarVoiceIcon` 預設值改為 `true`，於 `fromProperties()` 偵測 **`schema < 10` 時一律遷移覆寫為 `true` 一次**（因歷史 `schema < 2` 曾強制落盤 `false`，寫回 v10 後若用戶手動關閉即永久保留 `false`；匯入 v9 備份同理）；② 新增 `voiceCapsuleColor: Int = 1`（合法值域 `1..4`，缺值或超界清洗回 `1`）。<br>• `:app-settings` 全面廢除整檔覆蓋 `save()`，一律改用 `updateAtomic` Delta 轉換（搭配 `mutationSeq` 防止 `onResume()` 重載覆蓋尚未落盤的快速連點）。<br>• `fileStamp()` 改為單軌純 JDK `java.nio.file.Files.readAttributes(path, BasicFileAttributes)`（`minSdk = 28` 原生支援 API 26+），封裝值物件 `FileStamp(fileKey, epochSec, nano, size)`，Android 實機與 JVM 單元測試執行同一段程式碼，避免秒級等長寫入碰撞。 |
| **`SettingsUiStore`** | Credential Encrypted (`CE`) 儲存區 `SharedPreferences("fk_settings_ui")`（`:app-settings` 私有，不進入備份亦不污染 `:ime`） | 僅存放 2 個純 UI 狀態鍵：<br>• `last_primary_tab: Int`（`0 = 基本`、`1 = 進階`，預設 `0`；切至 `操作教學`、`贊助` 或觸發 Deep-Link 不覆寫）。<br>• `preferred_offline_voice_mode: Int`（合法值域 `1..3`：`1=Whisper`、`2=Zipformer`、`3=Hybrid` 雙擎混合，預設 `1`；任何將 `voiceEngineMode` 設為 `1..3` 的路徑皆同步寫入）。 |
| **單筆記憶體復原（`pendingUndo`）** | `SettingsActivity` 記憶體單一可空欄位（不落盤） | 結構為 `UndoAction(label, revertPrefs)`；觸發進階自訂覆寫或隱藏主開關恢復時，於 `mainFrame` 最頂層顯示原生 `FrameLayout` 底部 5 秒 `[復原]` 橫條（避讓 `maxOf(sys.bottom, ime.bottom)` 與 `previewOverlay` 高度），點擊以 `updateAtomic` 僅還原受影響欄位，不影響 `recentEmojisCsv` 等無關欄位。 |

---

### 3. `基本` 分頁 6 卡架構與純邏輯 `BasicSettingsProjection`

`BasicSettingsProjection` 位於 `:app-settings` 內（0 `android.*` import，可直接於 `:app-settings:testDebugUnitTest` 驗證），直接產出前進 Delta 與欄位級復原 `revertPrefs`：

```kotlin
data class VoiceAvailability(
    val whisperInstalled: Boolean,
    val zipformerInstalled: Boolean,
    val speechServiceReady: Boolean,
)

data class ProjectionMutation(
    val applyToPrefs: (KeyboardWanderPrefs) -> KeyboardWanderPrefs,
    val revertPrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)?,
    val nextPreferredOfflineVoiceMode: Int,
    val undoLabel: String?,
    val blockedMessage: String? = null,
)
```

`基本` 頁結構為：**頂部動態區（3 步啟用導引完成後縮成單行綠燈條 ＋ 常駐可見的隨手試打輸入條 `EditText`）→ 本機設定 4 卡 → 選用離線 AI 資源包 2 卡（明確標註「選用，免下載即可打字」）**。

#### 完整 6 張卡片控制項與投影規則表

| 卡片與控制項 | 資料來源 | 規則與預設常數 | 進階偏離時呈現 | 基本頁操作行為（無彈窗） |
| :--- | :--- | :--- | :--- | :--- |
| **卡 1｜中文輸入方式（4 選 1）** | `zhInputMode` | `DAQIAN_41 (0)`、`ZHUYIN_3X4 (1)`、`PINYIN_FULL (3)`、`PINYIN_DOUBLE (4)` | 若為 `STROKE (2)`、`ETEN26 (5)`、`HSU26 (6)`，4 鈕皆不高亮並顯示 `進階模式：<名稱>` 徽章（點擊跳進階 `ergonomics`） | 直接套用新模式；若原為 `{2,5,6}` 則顯示 5 秒 `[復原]` 橫條。 |
| **卡 1｜注音首碼簡拼** | `zhuyinShorthandEnabled` | 1:1 布林直映（與下詞預測分離） | 無 | 直接切換。 |
| **卡 2｜色系風格** | `themeId` | `跟隨系統`（`SYSTEM_AUTO_ID`）＋ `ThemeCatalog.FEATURED_THEME_IDS` 6 款：`breeze_mint`、`deep_mint`、`pure_white`、`oled_black`、`warm_paper`、`midnight_navy` ＋ 跳轉進階 22 款主題 | 若為其餘 16 款主題，顯示 `目前使用：<displayName> + 色票縮圖`（沿用既有 `ThemeCatalog.findById`） | 立即換膚；若覆寫非精選主題則顯示 5 秒 `[復原]`。 |
| **卡 3｜鍵盤高度（3 檔）** | `heightPercent` | `偏低 = 88%`、`標準 = 100%`、`偏高 = 116%` | 非上述 3 值時顯示 `進階自訂（<N>%）` | 僅更新 `heightPercent`（不動 `bottomOffsetDp` 與側邊距）；原為自訂值時顯示 5 秒 `[復原]`。 |
| **卡 3｜字體大小（3 檔）** | `fontScalePercent`, `candidateFontSp` | `標準 = (100%, 20sp)`、`大字 = (115%, 24sp)`、`最大 = (130%, 28sp)` | 任一不符時顯示 `進階自訂（<F>% · <C>sp）` | 同時套用兩欄位；原為自訂值時顯示 5 秒 `[復原]`。 |
| **卡 3｜開啟真實鍵盤四邊拖拉** | 動作觸發 | 先檢查 `wizardStep2Ok`（確認已設為預設鍵盤），聚焦頁頂可見之「隨手試打輸入條」拉起真鍵盤進入調整模式（刪除孤兒檔 `VisualKeyboardResizeCard.kt`） | 若 `sideMarginLeftDp > 0 || sideMarginRightDp > 0` 顯示副標 `已啟用單手邊距` | 直接啟動真鍵盤四邊拖拉（無需額外隱藏焦點元件）。 |
| **卡 4｜英文頂部數字列** | `numberRowEnglish` | 1:1 布林直映（標註僅影響英文鍵盤） | 無 | 直接切換。 |
| **卡 4｜候選列空時自動收合** | `showCandidateBar`, `candidateAutoCollapse` | 正常：`showCandidateBar == true` | 若 `showCandidateBar == false`，開關顯示關並亮出 `進階已完全隱藏` 徽章 | 開啟時同步恢復 `showCandidateBar = true` 並顯示 5 秒 `[復原]`。 |
| **卡 4｜智慧聯想與拼字建議** | `zhNextWordPredictions`, `englishSuggestionsEnabled`, `showCandidateBar` | 僅綁定此 2 項（不碰 `englishAutoCorrect`，避免空白鍵強制改寫用戶輸入的英文字母） | 部分開啟時開關亮啟用色並顯示 `進階自訂（僅開中文／僅開英文）` 徽章（點擊跳進階 `ergonomics`）；若 `showCandidateBar == false` 併顯隱藏提示 | 關閉設兩項為 `false`、開啟設兩項為 `true`（若 `showCandidateBar == false` 一併恢復 `true`）；凡覆寫半開狀態或恢復隱藏主開關皆提供 5 秒 `[復原]` 精確還原原組合。 |
| **卡 4｜頂部工具列自動收合** | `showTopToolbar`, `toolbarAutoCollapse` | 正常：`showTopToolbar == true` | 若 `showTopToolbar == false`，開關顯示關並亮出 `進階已隱藏工具列` 徽章 | 開啟時同步恢復 `showTopToolbar = true` 並顯示 5 秒 `[復原]`。 |
| **卡 4｜按鍵震動回饋** | `hapticEnabled` | 1:1 布林直映（保留進階 `hapticDurationMs`） | 無 | 直接切換。 |
| **卡 5｜語音雙源與離線雙包** | `voiceEngineMode`（`1=Whisper`, `2=Zipformer`, `3=Hybrid`, `4=Google`）＋ `preferredOfflineVoiceMode` ＋ `VoiceAvailability` | 上方 2 選 1：`離線語音 (1..3)` vs `Google 語音 (4)`。下方雙包用途命名：`即時串流版 (~190 MB)：邊說邊跳字`（Zipformer）、`整句精準版 (~153 MB)：說完停頓整句校正加標點`（Whisper） | 切至 Google 時下方雙包區**僅降飽和提示非使用中，不收合隱藏**（消除 0 模型時無法下載之死鎖）；`VOICE_HYBRID (3)` 顯示 `目前：進階雙擎混合` 徽章 | • 切 Google：先驗 `speechServiceReady`，不可用則回傳 `blockedMessage` 且不寫 prefs；可用則設 `4`（保留 `preferredOfflineVoiceMode`）。<br>• 切離線：優先恢復已安裝的 `preferredOfflineVoiceMode`，次選另一套已裝模型；皆未裝則維持 `voiceEngineMode = 4` 不寫 prefs 並提示點選下方任一包下載。<br>• 點擊已安裝包＝切換為使用中引擎（不觸發刪除）；若覆寫 `VOICE_HYBRID` 則附 5 秒 `[復原]`。 |
| **卡 5｜離線手寫下載列** | 直接消費 `DownloadUiState.handwriting`（不經 `BasicSettingsProjection`） | 獨立分隔列呈現 `繁體草書離線手寫包 (~18 MB)`（註明「長壓句號 `.` 開啟」）；四態：未下載／下載中（無百分比、不可取消）／已就緒／失敗重試 | 無 | 單擊啟動前景下載（移除原本無效的 `POST_NOTIFICATIONS` 詢問）。 |
| **卡 6｜離線翻譯包（中・英・日・韓）** | 直接消費 `DownloadUiState.translate`（不經 `BasicSettingsProjection`） | 1 句用途說明 ＋ 主按鈕 `一鍵下載常用四語（動態顯示剩餘語數與約 N*30 MB）` ＋ 4 語狀態膠囊（`zh / en / ja / ko`）；啟動前以每語 `45 MB`（`30 MB` 模型 ＋ `15 MB` 暫存解壓安全緩衝）預檢可用空間 | 無 | 單擊依序補抓缺少語種（移除無效的 `POST_NOTIFICATIONS` 詢問）；單語失敗即停剩餘佇列、保留已完成集合並更新按鈕為「重試剩餘 N 語」。 |

---

### 4. 四分頁導覽、進階分類拆分與單向同步

* **頂層 4 分頁**：`基本`（Tab 0）｜ `進階`（Tab 1）｜ `操作教學`（Tab 2，同步修正既有 `buildGestureGuideTab()` 內過時的「十字快捷分頁／一般設定／離線語音分頁」路徑文案）｜ `贊助`（Tab 3，移除 `$` 符號、維持暖金色高對比與單一 `SupportAndSponsorSection` 實例）。
* **進階頁語意分組（共 9 個折疊分類，移除重複 `support` 分類，收編 `flick`）**：
  1. **輸入與快捷**：`ergonomics`（中文輸入法、尺寸數值滑桿＋啟動真鍵盤按鈕［移除冗餘 `resizeModeBtns` 切換列］、手感與字卡細項，同步更新 `showToolbarVoiceIcon` 開關文案）、`flick`（八方向十字快捷：核對 `FlickCrossPreviewCanvas` 為靜態預覽＋點擊選單無手勢衝突，直接作為折疊分類）、`gestures`（手勢、繁簡詞彙、裝甲剪貼簿與常用信箱）。
  2. **外觀與離線資源**：`theme`（22 款完整主題畫廊）、`offline_ai`（語音引擎與抗噪／靜默秒數／**收音膠囊 4 色選擇**、手寫筆色／停頓、全 10 國翻譯包管理）。
  3. **安全備份與系統**：`vault`（SQLCipher 加密個人字典與 `.keyboardwanderbak`）、`sandbox`（打字試煉場與除錯診斷）、`pqc_updates`（抗量子更新核驗與零個資回報）、`about_licenses`（關於與開源授權）。
* **漸進式模組拆分與輕量同步**：
  * 遵循既有 `EncryptedVaultSection` / `ZeroPiiDebugSection` 單分類獨立 Section 慣例，`AdvancedSettingsSection` 僅為輕量容器，將較肥大的分類各自抽成 `ThemeGallerySection`、`OfflineAiModelsSection`、`FlickCustomizerSection`、`ErgonomicsAndGesturesSection`，各自持有獨立 `themeAppliers`（主題更新回呼清單），禁止於渲染期動態追加。
  * **複用既有靜音元件**：既有 `KeyboardWanderToggleSwitch.isChecked`、`SeekBar (if (fromUser))` 與橫向點擊列原生即不反向觸發回呼；僅將全 App 唯一會反向觸發的 2 處垂直 `RadioGroup`（`SettingsActivity.kt:1785, 1832`）改為點擊列，並讓各 builder 回傳極簡刷新閉包即可完成單向 `renderPrefs()`，不新建額外 UI 框架。
  * **Lazy Tab Inflation 與單純渲染策略**：`onCreate()` 僅載入（inflate）目標分頁；一般變更只刷新當前可見分頁，切換分頁或觸發 `onResume()`／`onRestoredCallback` 時同步一次當前狀態；明確轉發 `onActivityResult`、`onResume` 與 `onDestroy` 至已載入之進階子區塊。

---

### 5. 多模型下載協調器與跨進程 Deep-Link 路由

#### 單一觀察者 `SettingsDownloadCoordinator`（搭配純 Kotlin Gateway 介面）
* 透過輕量介面（`VoiceDownloadGateway`、`HandwritingGateway`、`TranslateGateway`、`AvailableSpaceProvider`）隔離 Android 服務與 `StatFs`，讓所有下載狀態機邏輯可直接於 `:app-settings` 純 JVM 測試驗證（無需 Robolectric）。
* **語音**：統一持有唯一 `VoiceModelDownloader.setListener()`；新增 `VoiceModelDownloader.isCancelling()` 供狀態查詢；下載請求攜帶 `selectOnComplete: Boolean`（基本頁為 `true`，完成即以 `updateAtomic` 切回離線引擎並更新 `preferred_offline_voice_mode`）；刪除目前使用中模型時自動回退另一套已裝模型。
* **手寫（0 AIDL 變更）**：[OfflineHandwritingService.kt](../../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineHandwritingService.kt) 新增 `downloading: AtomicBoolean`，下載開始停用 `idleShutdown` 60 秒自停、忽略重入下載，早期失敗與完成皆清旗標並重排 `idleShutdown`；`checkModelReady()` 偵測到 `downloading == true` 時**直接返回不發送 `onModelStatus(false)`**，根除 `onResume()` 誤清進度條且免改 `IHandwritingCallback.aidl`。協調器於 `bindService == false`、`onServiceDisconnected` 與 `onBindingDied` 均安全歸零下載態並報錯。
* **四語翻譯（0 AIDL 變更、0 `OfflineTranslateService` 改動）**：`app-settings/AndroidManifest.xml` 補上 `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|uiMode"`，使旋轉螢幕不銷毀 `SettingsActivity` 與進行中序列佇列；協調器冷啟動未收到首次 `onDownloadedModels` 前鎖定批次鈕；因下載為嚴格單筆序列，協調器直接讀取當前 `activeLangCode` 歸因失敗語言，無須修改 `OfflineTranslateService.kt`。

#### 跨進程 Deep-Link 路由規則（優先序：`CLIPBOARD > TRANSLATE > VOICE > HANDWRITING`）

5 個 Intent Extra 鍵名集中定義於 `:ipc-contract` 的 `SettingsIntentExtras`（含 `EXTRA_MISSING_LANGS = "missing_translate_langs"`）供 `:ime` 與 `:app-settings` 共用，路由函式 `resolveDeepLink()` 置於 `:app-settings`（約 15 行純邏輯）：

| Intent Extra | 條件 | 目標分頁與錨點 |
| :--- | :--- | :--- |
| `EXTRA_SCROLL_TO_CLIPBOARD` | 永遠 | `Tab 1 (進階)` → `gestures` / 剪貼簿區塊 |
| `EXTRA_SCROLL_TO_TRANSLATE` | `missingLangs.isNotEmpty()` 且全屬 `{zh,en,ja,ko}` | `Tab 0 (基本)` → 卡 6（離線翻譯包） |
| `EXTRA_SCROLL_TO_TRANSLATE` | `missingLangs` 為空或含其餘 6 語（`th/vi/fr/de/es/id`） | `Tab 1 (進階)` → `offline_ai` / 翻譯區塊 |
| `EXTRA_SCROLL_TO_VOICE` | `!OfflineModelRegistry.isAnyVoiceModelReady(ctx)` | `Tab 0 (基本)` → 卡 5（語音區）；通知欄 `PendingIntent` 同步補帶此 extra |
| `EXTRA_SCROLL_TO_VOICE` | 已有任一離線語音模型就緒 | `Tab 1 (進階)` → `offline_ai` / 語音區塊 |
| `EXTRA_SCROLL_TO_HANDWRITING` | 永遠（`:ime` 僅於未下載手寫模型提示鈕觸發，避免非同步競態） | `Tab 0 (基本)` → 卡 5（手寫下載列） |

執行後呼叫 `setIntent(intent)` 並消費 extra，且不覆寫 `last_primary_tab`。

---

### 6. `:ime` 工具列語音按鈕、高對比收音膠囊與無聲自動關閉

#### 6.1 頂部工具列翻譯鍵右側語音按鈕（[TopToolbarView.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/TopToolbarView.kt)）
* 不修改 `voiceIcon`（`ImeIcon.MIC`）圖示與 `makeIconPill` 樣式；調整加入順序使 `voiceBtn` 位於 `translateBtn` 正右側（`tradSimpBtn → clipboardBtn → translateBtn → voiceBtn`）。
* **修正可見性與安全隱藏**：將顯示條件改為 `voiceButtonVisible = showVoiceIcon && !armorOrSensitive`（不再因 `!voiceReady` 隱藏成 `View.GONE`；未下載離線包時設 `alpha = 0.50f`，點擊走既有 `VoiceModelPromptPanelView` 引導下載／切 Google）。`KeyboardWanderImeService.onStartInputView()` 於計算完 `isPasswordField` 與 `armorActive` 後再同步隱藏密碼框／離線裝甲／鎖屏下的 `voiceBtn`（`setArmorActive()` 同步控管）。
* **自動收合與 2 秒狀態提示**：`toolbarAutoCollapse = true` 時空輸入框依既有規則收合，首字輸入、複製文字或工具觸發即展開（需要空框常駐者可於基本頁卡 4 關閉收合）。新增 `TopToolbarView.showStatus(msg: String?, autoDismissMs: Long = 0L)`，以可取消 `statusClearRunnable`（重入、`onFinishInputView`、`onDetachedFromWindow` 自動取消）於 2 秒後清除 `statusBanner`，防止鎖死 `toolbarAutoCollapse`。

#### 6.2 右側加寬 4 色高對比收音膠囊（[VoiceBarView.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/VoiceBarView.kt)）
* `VoiceBarView` 背景維持鍵盤主題色 `palette.imeToolbarBg`；垂直 padding 調整為 `2dp`（在 `topHeaderStack` 固定 `36dp` 內提供 `32dp` 可用高度，杜絕裁切）；`statusText` 補上 `maxLines = 1` 與 `ellipsize = TextUtils.TruncateAt.END`，倒數文案（L173）改為 `（${silenceRemainingSec} 秒後自動關閉）`。
* 將右側 `VoiceWaveCircleView` 重構並更名為 `VoiceWaveCapsuleView`，固定目標尺寸 **`68dp × 30dp`**（左右圓角半徑 `height * 0.5f`，外圈脈動光暈內縮 `2dp` 繪製於 View 邊界內，無需複雜動態螢幕寬算式亦不裁切）。
* **收音態（`state == 2`）恆亮 4 色表**（不因靜音轉灰；對純白 `#FFFFFF` 5 條等化器聲波均通過 WCAG 2.1 非文字元件 `>= 3.0:1` 對比標準，並納入單元測試驗證）：
  * `1 = 警示紅`：`#E11D48`（對比度 `4.70:1`，預設）
  * `2 = 亮海青`：`#0284C7`（對比度 `4.10:1`）
  * `3 = 訊號翠綠`：`#059669`（對比度 `3.77:1`）
  * `4 = 暖亮橘`：`#EA580C`（對比度 `3.56:1`）
* 收音態以獨立 `ValueAnimator` 驅動外圈光暈（alpha `0.28..0.48`）與靜音呼吸基線聲波（發聲時隨音量跳動），於 `state != 2` 與 `onDetachedFromWindow()` 取消；非收音態（`1 / 3`）維持膠囊外框配主題色 `fnKeyBg` 避免形狀跳動。

#### 6.3 靜默超時自動完全關閉收音（[OfflineVoiceService.kt](../../android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt) & [KeyboardWanderImeService.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt)）
* 升級 `OfflineVoiceService.PROTOCOL_VERSION` 由 `3 → 4`，在 `IVoiceCallback.onStateChanged(sessionNonce, state)`（`Int` 型別，0 AIDL 簽章變更）拆分 **`4 = PAUSED_MANUAL`（用戶主動點擊停止）** 與 **`5 = CLOSED_SILENCE_TIMEOUT`（連續無聲達 `voiceSilenceTimeoutSec` 秒自動終止）**。
* **修復靜默計時遭重設之既有缺陷**：
  * Whisper（L649）與 Zipformer（L1015）處理手動按鍵觸發的 `interruptRequested` 時，僅清刷 PCM 緩衝與重置解碼串流，**禁止重設 `lastHumanSpeechMs`**。
  * Google 系統語音（L1538–1542）於 `onReadyForSpeech()` 輪詢重啟時**禁止重設 `lastActivityMs`**，僅在偵測到真實人聲／部分辨識／定稿結果時更新。
* `KeyboardWanderImeService.onStateChanged()` 收到 `state == 5` 時依序執行：① 若 `hasVoicePartialComposing`（代表目前編輯框仍有未定稿的語音組字內容）為 `true` 先呼叫 `currentInputConnection?.finishComposingText()` 並清回 `false`；② 呼叫完整語音關閉流程，重設 `voiceState = 0`、`activeVoiceNonce = 0L`、`voiceTempShowKeyboard = false`，關閉 `VoiceBarView` 並透過 `syncChromeVisibility()` 恢復 `TopToolbar`；③ 呼叫 `topToolbar.showStatus("無語音輸入，已自動關閉收音", autoDismissMs = 2000L)`。收到 `state == 4` 則僅結束組字進入手動暫停態，絕不誤顯無語音提示。

--------------------------------------------------------------------------------

## Alternatives Considered

### Alternative A: 維持原 4 分頁並在「一般設定」內疊加第二層「基本／進階」分段開關

* **Pros**: 既有 `十字快捷` 仍留在第一層導覽列，老用戶尋找路徑不變。
* **Cons**: 品牌列 ＋ 頂層 4 分頁 ＋ 次層切換條共佔約 130–150 dp 高度，壓縮首屏卡片空間；且 `十字快捷` 屬進階客製項目，留於頂層對新用戶造成干擾。
* **Reason for Rejection**: 垂直空間損耗過大且資訊層級冗餘，改為平鋪 `基本｜進階｜操作教學｜贊助` 並將 `十字快捷` 歸入 `進階` 折疊區。

### Alternative B: 將 `showCandidateBar` 綁進基本頁單一「關聯字卡」總開關

* **Pros**: 基本頁少 1 個開關。
* **Cons**: [KeyboardWanderImeService.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt#L1871-L1877) 中 `!prefs.showCandidateBar -> false` 優先短路，關閉後會同時癱瘓注音同音選字、離線手寫選字與精簡語音雙排字卡。
* **Reason for Rejection**: 破壞核心輸入與手寫／語音選字功能，改拆為「候選列空時自動收合」與「智慧聯想與拼字建議（僅綁 2 項）」兩個正交開關，完全隱藏留給進階頁。

### Alternative C: 進階自訂衝突時採「逐項確認彈窗」或「完全移除基本頁複合開關」

* **Pros**: 確認彈窗可強制二次確認；移除複合開關可省去半開態處理。
* **Cons**: 彈窗中斷操作且「覆蓋」用詞增加焦慮；移除複合開關讓新手無法於基本頁一鍵管理聯想建議。
* **Reason for Rejection**: 採立即套用 ＋ 原生底部 5 秒 `[復原]` 橫條，兼顧零中斷操作與不遺失進階細調；同時捨棄額外的 `stashed_smart_assist_mask` 持久化與深度 3 堆疊以降低跨頁耦合。

### Alternative D: 修復並保留頁內 `VisualKeyboardResizeCard` 假畫布拖拉

* **Pros**: 免去點擊呼叫真鍵盤的 1 次點擊。
* **Cons**: 既有元件硬鎖 `80..130%` / `0..80 dp` 會截斷進階數值、不支援左右單手邊距、在 `ScrollView` 內與上下捲動互搶手勢，且觸控熱區偏小並缺乏 TalkBack 語意操作。
* **Reason for Rejection**: 改用「3 檔高度 ＋ 3 檔字體 ＋ 複用既有真鍵盤四邊拖拉」並移除該未使用元件，兼顧精準度、無障礙與維護成本。

### Alternative E: 將 `BasicSettingsProjection` 與跨平台 JSON 測試向量放入 `:ipc-contract`

* **Pros**: 看似提早替 Stage 2 iOS 備好跨平台測試格式。
* **Cons**: `:ime` 直接依賴 `:ipc-contract`，會將設定頁 UI 投影與分頁路由編譯進斷網鍵盤二進位；且在無任何 iOS 程式碼前預建 JSON DSL 與多欄位常數抽象會增加 Stage 1 維護成本。
* **Reason for Rejection**: 違反模組邊界最小化原則，將 `BasicSettingsProjection` 移回 `:app-settings`（維持純 Kotlin 零 `android.*` 依賴以利未來對照），待 Stage 2 iOS 啟動再評估共用格式。

### Alternative F: 擴充 `ITranslateService.aidl`／`IHandwritingCallback.aidl` 與進程級下載單例

* **Pros**: 可將翻譯佇列完全移至 `:offline_ai` 並支援跨 Activity 重建。
* **Cons**: 改動兩個 AIDL 介面會連動迫使 `:ime` 修改回呼 stub，增加跨進程回歸風險與記憶體洩漏防禦樣板。
* **Reason for Rejection**: 透過 `app-settings/AndroidManifest.xml` 補齊 `configChanges` 保留旋轉佇列，並於 `OfflineHandwritingService.checkModelReady()` 下載中直接返回避免誤覆寫，以零 AIDL 變更達成同等穩定度。

### Alternative G: 整條 `VoiceBarView` 改為亮色底，或將 `:ime` 語音條改版拆成下一份設計

* **Pros**: 整條亮底面積最大；拆成兩份設計可縮小單次範圍。
* **Cons**: 整條亮底與 22 款主題視覺衝突過強；拆檔會造成剛重構的語音設定區塊（`voiceCapsuleColor` 與 `showToolbarVoiceIcon`）二次施工。
* **Reason for Rejection**: 維持 `VoiceBarView` 主題底色、僅將右側 `68dp × 30dp` 收音膠囊設為 4 色高對比亮底配 5 條白色聲波，並與本次設定重構一次交付。

--------------------------------------------------------------------------------

## Risks & Mitigations

| 風險情境 | 影響 | 具體緩解措施 |
| :--- | :--- | :--- |
| **`:offline_ai` 遭系統低記憶體（LMK / HyperOS）強殺或 AIDL 斷線** | 手寫／翻譯進度條卡死在 `Downloading`，或背景下載中斷。 | `SettingsDownloadCoordinator` 於 `onServiceDisconnected` 與 `onBindingDied` 主動重設進行中狀態並顯示可重試錯誤；已完成的 ML Kit 語種持久化於磁碟，重試僅補抓缺漏語種。 |
| **`v9 → v10` 遷移將 `showToolbarVoiceIcon` 覆寫為 `true`** | 少數於 v2–v9 手動關閉該開關的用戶會在升級後看到翻譯鍵右側出現語音按鈕。 | 遷移僅在 `schema < 10` 觸發一次；寫回 v10 後若用戶再次於進階頁關閉即永久維持 `false`；進階頁同步更新該開關文案方便查找。 |
| **吵雜環境下背景噪音觸發 VAD 導致靜默超時延後** | 環境底噪被判為人聲時，`lastHumanSpeechMs` 持續更新，延長自動關閉時間。 | 維持進階頁 3 段抗噪門檻（`voiceNoiseFilterLevel`）與右側恆亮高對比膠囊（讓用戶一眼看見仍在收音並單擊關閉），同時確保手動打字不再人為重設靜默計時。 |
| **`:ime` 與 `:app-settings` 同時寫入 `fk_prefs.properties`** | 跨進程檔案鎖短暫競爭，或 `onResume()` 重載覆蓋尚未寫盤的快速點擊。 | `:app-settings` 透過單執行緒 `saveExecutor` 序列執行 `updateAtomic` 並搭配單調遞增 `mutationSeq`（僅接受最新序號或磁碟時間戳更新），`:ime` 維持原有 FileChannel 跨進程鎖與原子 rename。 |
| **`fk_settings_ui`（`CE`）被清除或換機未隨 `.keyboardwanderbak` 備份** | 重裝或換機後 `last_primary_tab` 與 `preferred_offline_voice_mode` 回復預設。 | `last_primary_tab` 預設安全落回 `0 (基本)`；`preferred_offline_voice_mode` 缺失時依目前 `voiceEngineMode` 或已安裝模型自動推斷，不影響任何核心功能。 |

--------------------------------------------------------------------------------

## Non-Functional Requirements

* **Security & Privacy（安全與合規）**：
  * `:ime` 模組維持零網路權限與零網路／廣告／IAP／遙測符號（由 `./gradlew :app:verifyStage0Isolation` 自動檢驗 Gate 4A / 4B / 4C1 / 4C2 / 4C3）；`BasicSettingsProjection.kt` 置於 `:app-settings` 且維持零 `android.*` import。
  * `SettingsActivity` 維持 `FLAG_SECURE`（Release 建置）、`filterTouchesWhenObscured = true`、`setHideOverlayWindows(true)` 與 `ACCESSIBILITY_DATA_SENSITIVE_YES`。
  * `ZeroPiiDebugSection` 僅直接從 `KeyboardWanderPrefs` 讀取非敏感欄位 `prefs_schema_version` 與 `voice_capsule_color`（沿用既有 `snake_case` JSON 鍵名，不含個資或 UI 投影狀態）。
* **Performance & Latency（效能與冷啟動）**：
  * 透過 Lazy Tab Inflation，`onCreate()` 僅建立目標分頁 View 樹（目標 `基本` 頁冷啟動 View 數 `<= 160`）；主題切換僅重繪當前可見分頁，不重建背景隱藏分頁之 22 款主題網格。
  * 滑桿拖曳區分 `onLiveChange`（僅更新預覽）與 `onCommitChange`（放手始透過 `saveExecutor` 呼叫 `updateAtomic`），避免主執行緒磁碟 I/O 阻塞與高頻 `fsync`。
* **Backward Compatibility & Rollback（相容性與回滾）**：
  * `KeyboardWanderPrefs` 升為 `schemaVersion = 10`、`KeyboardWanderBackupCodec.SCHEMA_VERSION` 維持 `1`；舊版 App 匯入 v10 備份會安全忽略未知鍵 `voiceCapsuleColor`，v9 升級與備份匯入由 `fromProperties()` 補齊預設值並清洗 `voiceCapsuleColor.coerceIn(1, 4)`。
  * `app-settings/AndroidManifest.xml` 宣告 `configChanges` 並於 `onSaveInstanceState` 保存 `selectedTabIndex` 與折疊狀態，確保螢幕旋轉與系統深淺切換不遺失進度與位置。

--------------------------------------------------------------------------------

## Additional Resources

* [MASTER-BLUEPRINT.md](../../MASTER-BLUEPRINT.md)（產品定位、雙平台記憶體／氣隙／合規總綱）
* [AGENTS.md](../../AGENTS.md)（零個資、實體斷網、開源授權紅黑榜與 iOS 40MB 規範）
* [01-PRD-Product-Requirements.md](../01-PRD-Product-Requirements.md)（雙平台產品規格與 `.langpack` 規範）

## Future Improvements

* **Stage 2 iOS SwiftUI 設定中心對齊**：參照本文件 4 分頁與 6 卡資訊架構及 `BasicSettingsProjection` 規則實作原生 SwiftUI 設定中心；依 iOS 系統限制隱藏鍵盤內系統聽寫選項、在 `hasFullAccess == false` 時明示震動限制、並對接 Apple Translation 系統 Sheet；跨平台換機備份則於 `.keyboardwanderbak` 保留 `prefsProperties` 同時擴充純 UTF-8 JSON `prefsMap` 與平台消毒層（不支援 `voiceEngineMode = 4` 時降級回離線引擎）。
* **進階分頁關鍵字快速篩選（V1.1）**：於 `進階` 分頁頂部加入即時搜尋列，縮短定位單一原子設定的時間。
* **背景翻譯前景服務（V1.1）**：視用戶需求將四語翻譯批次排程下沉為附系統進度通知之獨立前景下載任務。

--------------------------------------------------------------------------------

## Detailed Implementation Plan

實作切分為 **4 個可獨立編譯與測試的增量階段**，每階段完成後須通過對應 Checkpoint 指令始進入下一階段。

### Phase 1：跨進程契約、主題常數與單元測試

#### 1. `android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt` (Modify)
* **Type / Scope**: 跨進程 DE 設定契約（`:ipc-contract`）
* **Proposed Changes**:
  * 新增常數 `const val CURRENT_SCHEMA_VERSION = 10` 取代 `toProperties()` 內硬編碼 `"9"`（`KeyboardWanderBackupCodec.SCHEMA_VERSION` 維持 `1`）。
  * 將 `showToolbarVoiceIcon` 預設值改為 `true`，並於 `fromProperties()` 在 `schema < 10` 時一律遷移為 `true`（僅升版觸發一次）。
  * 新增欄位 `voiceCapsuleColor: Int = 1`（合法值域 `1..4`，缺值預設 `1`、`coerceIn(1, 4)` 清洗，同步讀寫 `toProperties()`）；並於 companion 定義 4 色常數 `VOICE_CAPSULE_COLORS`（`#E11D48`、`#0284C7`、`#059669`、`#EA580C`）供 `:ime`、`:app-settings` 與單元測試對比度稽核共用。
  * 將 `PrefsCache.stamp` 改為值物件 `FileStamp(fileKey: Any?, epochSec: Long, nano: Int, size: Long)`，透過單軌 `java.nio.file.Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)` 實作（Android API 28+ 與 JDK 17 JVM 共用同一路徑，無雙軌回退）。

#### 2. `android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/ThemeCatalog.kt` (Modify)
* **Type / Scope**: 主題目錄常數（`:ipc-contract`）
* **Proposed Changes**: 沿用既有 `findById(id: String)`（L647），僅新增 `val FEATURED_THEME_IDS = listOf("breeze_mint", "deep_mint", "pure_white", "oled_black", "warm_paper", "midnight_navy")`。

#### 3. `android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/SettingsIntentExtras.kt` (Create)
* **Type / Scope**: 跨模組 Deep-Link Intent Extra 常數（`:ipc-contract`，0 `android.*` 依賴）
* **Proposed Changes**: 收斂 5 個跨進程鍵名常數供 `:ime` 與 `:app-settings` 共用，避免 `:ime` 違反 Gate 4B 依賴 `:app-settings`：`EXTRA_SCROLL_TO_HANDWRITING`、`EXTRA_SCROLL_TO_VOICE`、`EXTRA_SCROLL_TO_TRANSLATE`、`EXTRA_SCROLL_TO_CLIPBOARD`、`EXTRA_MISSING_LANGS = "missing_translate_langs"`。

#### 4. `android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/KeyboardWanderIpcUnitTest.kt` (Modify)
* **Type / Scope**: `:ipc-contract` JVM 單元測試
* **Proposed Changes**:
  * 更新 `L198` 斷言為 `assertEquals("10", props.getProperty("schemaVersion"))`；更新 `L33`（`schemaVersion=1` 遷移測試）斷言為 `assertTrue(p.showToolbarVoiceIcon)`。
  * 新增 v9 → v10 遷移測試（舊檔顯式 `showToolbarVoiceIcon=false` 於 `schema=9` 升級遷為 `true`，`schema=10` 顯式 `false` 則保留 `false`；`voiceCapsuleColor` 缺值為 `1`、超界 `0/9` 清洗至 `1..4`）。
  * 新增 `VOICE_CAPSULE_COLORS` 4 色對 `#FFFFFF` 之 WCAG 2.1 相對亮度對比度斷言（全數 `>= 3.0`）、`ThemeCatalog.FEATURED_THEME_IDS` 6 項皆可由 `findById()` 解析、`.keyboardwanderbak` 舊版與新版 round-trip（鎖定 `BackupCodec.SCHEMA_VERSION == 1`），以及 `FileStamp` 同秒等長變更不命中過期快取測試。

* **Phase 1 Checkpoint**: `./gradlew :ipc-contract:testDebugUnitTest` 全部通過。

---

### Phase 2：`:offline_ai` 與 `:ime` 工具列語音鈕、高對比收音膠囊與靜默自動關閉

#### 5. `android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineVoiceService.kt` (Modify)
* **Type / Scope**: 本機語音辨識服務（`:offline_ai`）
* **Proposed Changes**:
  * 將 `PROTOCOL_VERSION` 由 `3` 升為 `4`；於 Whisper、Zipformer/Hybrid 與 Google 系統語音三條管線中，將靜默超時終止回呼狀態碼改為 **`5`（`CLOSED_SILENCE_TIMEOUT`）**，保留 **`4`（`PAUSED_MANUAL`）** 專供 `finishSession()` 手動結束使用。
  * 修正手動打字重設靜默計時缺陷：Whisper（L649）與 Zipformer（L1015）處理 `interruptRequested` 時只清刷 PCM 緩衝與重置解碼串流，**禁止重設 `lastHumanSpeechMs`**。
  * 修正 Google 系統語音重設靜默計時缺陷：`onReadyForSpeech()`（L1538–1542）輪詢重啟時**禁止重設 `lastActivityMs`**，僅於 `onBeginningOfSpeech` / `onPartialResults` / `onResults` 偵測到語音時更新。

#### 6. `android-app/offline_ai/src/main/java/com/keyboardwander/offlineai/OfflineHandwritingService.kt` (Modify)
* **Type / Scope**: 本機離線手寫服務（`:offline_ai`）
* **Proposed Changes**: 新增 `downloading: AtomicBoolean`；`downloadModel()` 入口若已下載中直接忽略重入，啟動時取消 `idleShutdown` 60 秒自停並設 `downloading = true`，所有成功／早期錯誤／異常分支皆清回 `false` 並呼叫 `rescheduleIdle()`；`checkModelReady()` 於 `downloading.get() == true` 時直接返回（不發 `onModelStatus(false)`），避免 `onResume()` 誤覆寫下載進度且無須修改 `IHandwritingCallback.aidl`。

#### 7. `android-app/ime/src/main/java/com/keyboardwander/ime/TopToolbarView.kt` (Modify)
* **Type / Scope**: 鍵盤頂部工具列視圖（`:ime`）
* **Proposed Changes**:
  * 不修改 `voiceIcon`（`ImeIcon.MIC`）與 `makeIconPill` 樣式；調整 `addView` 順序將 `voiceBtn` 置於 `translateBtn` 正右側（`tradSimpBtn → clipboardBtn → translateBtn → voiceBtn`）。
  * 修正可見性條件為 `voiceButtonVisible = showVoiceIcon && !armorActive`（不受 `!voiceReady` 隱藏，未就緒時以 `alpha = 0.50f` 顯示供點擊觸發引導面板），並於 `setArmorActive()` 同步隱藏／恢復 `voiceBtn`。
  * 擴充 `showStatus(msg: String?, autoDismissMs: Long = 0L)`，以單一可取消 `statusClearRunnable` 於 `autoDismissMs > 0` 時自動清除 `statusBanner` 並通知 `onNoticeChanged`，於重入與 `onDetachedFromWindow()` 取消排程。

#### 8. `android-app/ime/src/main/java/com/keyboardwander/ime/VoiceBarView.kt` (Modify)
* **Type / Scope**: 鍵盤頂部語音狀態條（`:ime`）
* **Proposed Changes**:
  * 維持 `VoiceBarView` 整體底色綁定 `palette.imeToolbarBg`，將上下 padding 調為 `dp(2f)` 以在 `36dp` 容器內保留 `32dp` 高度防裁切；為 `statusText` 補上 `maxLines = 1` 與 `ellipsize = TextUtils.TruncateAt.END`；將 L173 倒數文字改為 `（${silenceRemainingSec} 秒後自動關閉）`。
  * 將 `VoiceWaveCircleView` 重構更名為 `VoiceWaveCapsuleView`，尺寸固定 **`68dp × 30dp`**（左右圓角半徑取 `height * 0.5f`，外圈脈動光暈內縮 `2dp` 繪製於邊界內），新增 `setVoiceCapsuleColor(colorIndex: Int)` 讀取 `KeyboardWanderPrefs.VOICE_CAPSULE_COLORS`。
  * `state == 2 (LISTENING)` 期間無論是否正在發聲皆恆亮選定亮色並繪製 5 條純白 `#FFFFFF` 等化器聲波（無聲時呈微幅呼吸基線、發聲時隨 `level` 跳動）＋ 獨立 `ValueAnimator` 驅動外圈光暈（於 `state != 2` 與 `onDetachedFromWindow()` 取消）；非收音態（`1 / 3`）維持膠囊外框配主題色 `fnKeyBg`。

#### 9. `android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt` (Modify)
* **Type / Scope**: Android IME 主服務（`:ime`）
* **Proposed Changes**:
  * 於 `onStartInputView()` 在計算完 `isPasswordField` 與 `armorActive` 後設定 `topToolbar.configureToolbar(...)` 與 `topToolbar.setArmorActive(sensitive)`，並同步呼叫 `voiceBar.setVoiceCapsuleColor(prefs.voiceCapsuleColor)`。
  * 修改 `voiceCallback.onStateChanged(sessionNonce, state)`：收到 **`state == 5 (CLOSED_SILENCE_TIMEOUT)`** 時，先完成並清除 `hasVoicePartialComposing`（呼叫 `finishComposingText()`），再執行完整語音關閉流程（重設 `voiceState = 0`、`activeVoiceNonce = 0L`、`voiceTempShowKeyboard = false`、關閉 `VoiceBarView`、呼叫 `syncChromeVisibility()` 恢復 `TopToolbar`），最後呼叫 `topToolbar.showStatus("無語音輸入，已自動關閉收音", autoDismissMs = 2000L)`；收到 **`state == 4 (PAUSED_MANUAL)`** 則僅完成組字進入手動暫停態不顯示無語音提示；於 `onFinishInputView()` 取消任何未到期之狀態列提示。
  * 新增 `lastMissingTranslateLangs: List<String>`，於 `txCallback.onPairStatus` / `onError(errorCode == 2)` 記錄、於關閉翻譯或語言切換時清除，並於 `openSettingsFromKeyboard()` 改用 `SettingsIntentExtras.*` 常數附帶 `EXTRA_MISSING_LANGS`。

* **Phase 2 Checkpoint**: `./gradlew :offline_ai:assembleDebug :ime:assembleDebug :app:verifyStage0Isolation` 全部通過。

---

### Phase 3：`:app-settings` 測試基建、純邏輯投影與下載協調器

#### 10. `android-app/app-settings/build.gradle.kts` (Modify)
* **Type / Scope**: Gradle 建置與測試設定（`:app-settings`）
* **Proposed Changes**: 補入 `testImplementation("junit:junit:4.13.2")`，建立 `:app-settings` 純 JVM 單元測試基建。

#### 11. `android-app/app-settings/src/main/AndroidManifest.xml` (Modify)
* **Type / Scope**: Activity 組態聲明（`:app-settings`）
* **Proposed Changes**: 將 `SettingsActivity` 的 `android:configChanges` 擴展為 `orientation|screenSize|screenLayout|smallestScreenSize|uiMode`，使螢幕旋轉不銷毀 Activity 與進行中的翻譯下載佇列。

#### 12. `android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsUiStore.kt` (Create)
* **Type / Scope**: 設定頁私有 UI 狀態儲存（`:app-settings`）
* **Proposed Changes**: 封裝 `SharedPreferences("fk_settings_ui")`，提供 `readLastPrimaryTab() / writeLastPrimaryTab(tab)`（限 `0 | 1`）與 `readPreferredOfflineVoiceMode() / writePreferredOfflineVoiceMode(mode)`（限 `1..3`，預設 `1`）。

#### 13. `android-app/app-settings/src/main/java/com/keyboardwander/settings/BasicSettingsProjection.kt` (Create)
* **Type / Scope**: 純 Kotlin 投影與動作轉換引擎（`:app-settings`，0 `android.*` import）
* **Proposed Changes**: 實作 Technical Plan §3 之 `VoiceAvailability`、`BasicViewState`、`sealed interface BasicAction`、`ProjectionMutation(applyToPrefs, revertPrefs, nextPreferredOfflineVoiceMode, undoLabel, blockedMessage)`、`project()` 與 `applyAction()`，並附帶純函式 `resolveDeepLink(...)`（優先序 `CLIPBOARD > TRANSLATE > VOICE > HANDWRITING`，空陣列導向進階頁，`EXTRA_SCROLL_TO_HANDWRITING` 固定導向 `Tab 0 卡 5`）。

#### 14. `android-app/app-settings/src/main/java/com/keyboardwander/settings/VoiceModelDownloader.kt` (Modify)
* **Type / Scope**: 語音模型下載器（`:app-settings`）
* **Proposed Changes**: 補上 `fun isCancelling(): Boolean = inFlight.get() && cancelFlag.get()`；於 `buildSettingsPendingIntent()` 附加 `SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE = true`。

#### 15. `android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsDownloadCoordinator.kt` (Create)
* **Type / Scope**: 單一模型下載協調層（`:app-settings`）
* **Proposed Changes**: 抽出純 Kotlin 核心狀態機 `DownloadStateMachine`（依賴 `VoiceDownloadGateway`、`HandwritingGateway`、`TranslateGateway`、`AvailableSpaceProvider` 介面以支援無 Robolectric 的純 JVM 測試）與 Android 橋接實作；統一接管語音 `selectOnComplete` 與刪除回退、手寫 `bindService` 失敗／`onServiceDisconnected`／`onBindingDied` 安全歸零、以及四語翻譯冷啟動 `modelsLoaded` 鎖定、`45 MB/語` 可用空間預檢、序列化 `activeLangCode` 錯誤歸因與單語失敗停佇列保留已完成集合。

#### 16. `android-app/app-settings/src/test/java/com/keyboardwander/settings/BasicSettingsProjectionTest.kt` (Create)
* **Type / Scope**: 純 JVM 單元測試（`:app-settings`）
* **Proposed Changes**: 覆蓋 3 檔高度／字體預設與自訂 `revertPrefs`、精選 6 主題 vs 16 進階主題、輸入法 4 選 1 vs `{2,5,6}`、智慧聯想 4 種 2-bit 組合與 `showCandidateBar`/`showTopToolbar` 恢復還原、語音 2-way 切換與 `VOICE_HYBRID` / 0 模型防呆、6 條 `resolveDeepLink()` 路由分支（含空陣列與多 extra 優先序），並內嵌靜態檢查斷言確認 `BasicSettingsProjection.kt` 原始碼不含 `import android.`。

#### 17. `android-app/app-settings/src/test/java/com/keyboardwander/settings/SettingsDownloadCoordinatorTest.kt` (Create)
* **Type / Scope**: 純 JVM 單元測試（`:app-settings`）
* **Proposed Changes**: 透過 fake gateway 驗證語音 `Idle → Downloading → Cancelling → Idle`、`selectOnComplete` 切回離線與刪除回退、手寫 `bindService` 失敗／斷線復原、以及四語翻譯冷啟動鎖定／空間不足拒絕／第 3 語失敗保留前 2 語並正確歸因 `activeLangCode`。

* **Phase 3 Checkpoint**: `./gradlew :app-settings:testDebugUnitTest` 全部通過。

---

### Phase 4：`:app-settings` 四分頁 UI 重組、孤兒檔清理與文件更新

#### 18. `android-app/app-settings/src/main/java/com/keyboardwander/settings/VisualKeyboardResizeCard.kt` (Delete)
* **Type / Scope**: 未使用元件清理（`:app-settings`）
* **Proposed Changes**: 刪除該檔案，確認專案無任何殘留引用。

#### 19. `android-app/app-settings/src/main/java/com/keyboardwander/settings/PinyinSettingsHelper.kt` (Modify)
* **Type / Scope**: 進階拼音子區塊（`:app-settings`）
* **Proposed Changes**: 將回呼由全包 `onPrefsChanged: (KeyboardWanderPrefs) -> Unit` 改為 `onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit` 以走 `updateAtomic` Delta，並於回傳的 `renderPrefs()` 函式中同步刷新雙拼方案與模糊音選中樣式。

#### 20. `android-app/app-settings/src/main/java/com/keyboardwander/settings/BasicSettingsSection.kt` (Create)
* **Type / Scope**: Tab 0 `基本` 分頁視圖（`:app-settings`）
* **Proposed Changes**: 實作獨立 `basicThemeAppliers`、頂部動態啟用導引（3/3 收折）＋ 可見隨手試打輸入條 `EditText`（同時供 `launchLiveKeyboardResize()` 聚焦複用）、本機設定 4 卡與選用離線包 2 卡（卡 5 Google 模式下雙包區降飽和不收合；點擊已安裝語音包設為使用中引擎；手寫與翻譯皆採直接前景啟動不詢問 `POST_NOTIFICATIONS`），並提供 `renderPrefs()`、`applyPalette()`、`renderDownloads()`。

#### 21. `android-app/app-settings/src/main/java/com/keyboardwander/settings/AdvancedSettingsSection.kt` 暨分類子檔（`ThemeGallerySection.kt`、`OfflineAiModelsSection.kt`、`FlickCustomizerSection.kt`、`ErgonomicsAndGesturesSection.kt`）(Create)
* **Type / Scope**: Tab 1 `進階` 輕量容器與 4 個高密度分類 Section（`:app-settings`）
* **Proposed Changes**:
  * `AdvancedSettingsSection` 僅管理 3 個語意群組標題與 9 個折疊分類（歸入 `flick`、移除重複 `support` 贊助分類）並轉發 `onActivityResult` / `onResume` / `onDestroy`。
  * `ErgonomicsAndGesturesSection`：移除 `resizeModeBtns` 切換列（直接並列數值滑桿＋啟動真鍵盤按鈕），同步更新 `showToolbarVoiceIcon` 開關文案為「工具列顯示語音按鈕（翻譯鍵右側）」，串接新版 `PinyinSettingsHelper`。
  * `OfflineAiModelsSection`：將僅有的 2 處垂直 `RadioGroup`（語音引擎、精簡語音模式）改為靜音點擊列徹底消除重入迴圈；新增「收音膠囊亮色」4 色色票列綁定 `prefs.voiceCapsuleColor`；移除手寫與翻譯的無效 `POST_NOTIFICATIONS` 詢問；各控制項回傳極簡刷新閉包支援 `renderPrefs()`。
  * `ThemeGallerySection` 與 `FlickCustomizerSection`：自 `SettingsActivity.kt` 抽出並持有獨立 `themeAppliers`。

#### 22. `android-app/app-settings/src/main/java/com/keyboardwander/settings/SettingsActivity.kt` (Modify)
* **Type / Scope**: 設定中心主外殼（`:app-settings`）
* **Proposed Changes**:
  * 頂部 4 分頁改為 `基本` ｜ `進階` ｜ `操作教學` ｜ `贊助`（移除 `$` 符號、維持暖金色樣式）。
  * 實作 Lazy Tab Inflation（`onCreate` 僅載入目標分頁）、「只刷新可見頁 ＋ 切頁即同步」、以及 `SettingsUiStore` 分頁記憶與 `onSaveInstanceState` 恢復。
  * 全面改用 `mutatePrefsDelta(transform)` 經 `saveExecutor` 呼叫 `KeyboardWanderPrefs.updateAtomic()`（搭配 `mutationSeq` 防重載覆蓋），於 `mainFrame` 底部新增原生 `FrameLayout` 單筆 5 秒 `[復原]` 橫條（避讓 `WindowInsets.Type.ime()` 與 `previewOverlay`）。
  * 更新 `launchLiveKeyboardResize()`：檢查 `wizardStep2Ok` 後直接聚焦 `BasicSettingsSection` 頂部可見的隨手試打輸入條（若停在 `進階` 頁則切至 `基本` 頁聚焦）。
  * 串接 `BasicSettingsProjection.resolveDeepLink()` 與 `SettingsIntentExtras.*`（於 `onNewIntent()` 呼叫 `setIntent` 並消費 extra），於 `onResume()` 與 `onRestoredCallback` 統一刷新可見分頁。
  * 更新 `buildGestureGuideTab()` 內過時的導覽路徑文字（改為「進階 → 八方向十字快捷」與「基本／進階」）。

#### 23. `android-app/app-settings/src/main/java/com/keyboardwander/settings/ZeroPiiDebugSection.kt` (Modify)
* **Type / Scope**: 零個資除錯報告（`:app-settings`）
* **Proposed Changes**: 於既有的 `snake_case` 除錯 JSON 僅從 `KeyboardWanderPrefs` 補入 `prefs_schema_version`（`KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION`）與 `voice_capsule_color`，不耦合 UI 投影或復原計數。

#### 24. `MASTER-BLUEPRINT.md` (Modify)
* **Type / Scope**: 專案總綱文件
* **Proposed Changes**: 更新第五章設定中心與語音互動說明，同步記載 4 分頁基本／進階分層、工具列翻譯鍵右側語音按鈕、4 色高對比收音膠囊與靜默自動關閉收音行為。

* **Phase 4 Checkpoint**: 執行下方完整 Verification Plan。

---

### Verification Plan

* **Compilation / Build**:
  * 於 `android-app/` 執行：`./gradlew :ipc-contract:assembleDebug :offline_ai:assembleDebug :ime:assembleDebug :app-settings:assembleDebug :app:assembleDebug`（確認零編譯錯誤與專案內零 `VisualKeyboardResizeCard` 引用）。
* **Unit Tests**:
  * 於 `android-app/` 執行：`./gradlew :ipc-contract:testDebugUnitTest :app-settings:testDebugUnitTest`，要求 `KeyboardWanderIpcUnitTest`（含 v9→v10 遷移、4 色 WCAG `>= 3.0:1` 對比度、`FileStamp` 同秒變更）、`BasicSettingsProjectionTest`（含 `BasicSettingsProjection.kt` 零 `import android.` 檢查）與 `SettingsDownloadCoordinatorTest` 全部通過。
* **Air-Gap & Compliance Static Gate**:
  * 於 `android-app/` 執行：`./gradlew :app:verifyStage0Isolation`（自動執行 Gate 4A 合併 Manifest 權限隔離、Gate 4B `:ime` 依賴隔離、Gate 4C1 `:ime` AAR Bytecode 禁網與禁廣告／IAP 掃描、Gate 4C2/4C3 原生函式庫檢查）。
* **Manual / Real-Device E2E Smoke Matrix（涵蓋 CUJ 1–6）**:
  1. **基本設定與頁內試打（CUJ 1）**：完成 3/3 啟用確認自動收折 → 60 秒內完成挑精選主題、3 檔高度／字體與「開啟真實鍵盤四邊拖拉」→ 點擊頁頂隨手試打條確認可正常取得焦點並喚出鍵盤即時反映設定。
  2. **選用離線包下載與雙源切換（CUJ 2）**：下載即時串流／整句精準語音包 → 切至 Google（含無 Google 語音機型驗證不寫入無效狀態值，且下方雙包區未收合可點下載）再切回離線確認自動恢復原引擎 → 一鍵下載缺少之四語翻譯包，期間旋轉螢幕驗證不中斷佇列，並模擬斷網驗證保留已完成語種與單鍵重試。
  3. **無彈窗單步復原與雙頁同步（CUJ 3）**：於進階頁自訂字體 `112% / 26sp`、僅開中文聯想、關閉 `showTopToolbar` → 回基本頁操作確認無確認彈窗、原生底部 5 秒 `[復原]` 橫條不被預覽疊層或鍵盤遮擋且點擊還原操作前數值 → 切回進階頁確認所有開關同步無閃爍或數值回彈。
  4. **Deep-Link 路由分支與備份還原（CUJ 4）**：從 `:ime` 觸發 4 個 Intent Extra 對應的 6 條路由分支（剪貼簿、泰文翻譯、中英翻譯、未裝／已裝語音、未裝手寫）→ 確認路由至目標分頁與區塊且旋轉螢幕不重複觸發；匯入 v9 `.keyboardwanderbak` 驗證雙分頁同步更新且後續設定操作不覆寫清除 `recentEmojisCsv`。
  5. **贊助單一入口與合規檢查（CUJ 5）**：巡檢 4 分頁確認僅頂層第 4 分頁 `贊助`（無 `$` 符號）顯示 `SupportAndSponsorSection`，`基本` 與 `進階` 頁無重複贊助卡且無外部付款連結。
  6. **工具列語音按鈕、4 色收音膠囊與靜默自動關閉（CUJ 6）**：確認翻譯鍵 `[a文]` 正右側顯示既有樣式語音按鈕（未裝包呈半透明且點擊開引導面板，進密碼框／金融 App 自動隱藏）；啟動收音並於 `pure_white`（淺）與 `oled_black`（深）主題下切換 4 色驗證僅右側 `68dp × 30dp` 膠囊恆亮且 5 條白波清晰無裁切；切回手動打字持續敲鍵 8 秒不開口，確認自動完成組字、停止錄音、收起語音條回復工具列並於 2 秒後自動清除狀態提示；另測手動點擊膠囊停錄確認不誤報無語音提示。
