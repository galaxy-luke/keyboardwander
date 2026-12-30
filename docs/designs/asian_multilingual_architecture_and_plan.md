# 亞洲多國語言鍵盤架構計畫書與零回歸防護設計（里程碑 M1 ＋ M2）

> **文件狀態**：M0 ＋ M1（已完成雙軸 Code Review 與修補 `f9913f9`）＋ M2（Google `Mozc` `83e3c2bc` `BSD-3-Clause` + NAIST/ICOT/PD 授權齊備、`FKDICT01 kind=7` 正式詞庫 `ja_mozc_v1.fkdict` 與雙簽清單 `v2026123001` 已發布 R2 並驗證通過、`JaKanjiMmapReader` 前綴補全已改為依 Mozc `cost` 排序）＋ M3（零詞庫東南亞 5 語 `id_ms` / `tl_ph` / `my_mm` / `km_kh` / `lo_la` 已擴充至共 9 語，`:ime` 主程式零改動）＋ 合併前 4 份權威文件同步皆已於獨立分支 `feat/asian-multilingual-stage1` 完成（L1 編譯期旗標 `kw.multilingual=false` 預設關閉，待使用者指示合併 `main`；採納 §6 #4 `EXT_LANG`／`ExtLanguageId` 命名）  
> **基準版本**：`v1.5.77 / versionCode 156 / Prefs schema 32 / C++ ABI v7`  
> **審查修訂**：`2026-12-30` 已對 `v1.5.77` 實際程式碼逐項核實（修正健檢數據、接點清單 6 → 12 處（第二輪再擴至 ImeService 18 處）、補齊異動清冊、定案 4 項語言規格；詳見各節「審查」標註）  
> **第二輪審查（全盤影響評估）**：`2026-12-30` 再對 `v1.5.77` 全系統做影響掃描：新增 **8 個原稿遺漏接點**（個人學習／下一詞預測洩漏、游標外移組字殘留、翻譯模式、繁簡鍵、長按次字元）、發現 **Gate 4C1 靜默略過風險**、M2 改為**複用既有 `OverlayPackStore`／`OverlayPackMountRegistry`**（不另建 `langpacks/` 與新 Registry），並新增「M0 行為中性重構 ＋ 三層熔斷 ＋ 擴容契約」；詳見**第五章**。  
> **第三輪實碼核對**：`2026-12-30` 對照 `ipc-contract/build.gradle.kts`、`pixel-board/build.gradle.kts`、`OverlayPackStore.kt`、`OverlayPackMountRegistry.kt` 補齊 5 項實作契約：`:ipc-contract` 放 `ExtLanguageCatalog` 解除循環依賴、`:multilingual` 改輸出純資料 `ExtKeyCell`（由 `:ime` 轉 `KeySpec`）、韓文單獨初聲改採相容字母 `U+3131..U+314E`、修正日文 `ra-men` 長音範例與主層快滑入口、補註 M0-d `buildConfig = true` 與 M2 `ALLOWED_TARGET_NAME_REGEX`／`computeStamp()` 接縫並整理 §4 清冊縮排。  
> **核心原則**：**絕對不破壞現行準備正式上架之繁中／簡中／英文／語音／手寫／翻譯／抗量子系統**；以獨立隔離模組、預設關閉零負擔、獨立開發分支與完整 Gate 4 守門推進。

> **與 MASTER-BLUEPRINT 之差異聲明（審查新增）**：Blueprint §3.1 #9 與 Stage 3 原以 C++ `ILanguageEngine` 抽象驅動多語，並承諾「僅由後台下發 `.langpack` 即可熱掛載新語言、免改鍵盤底層」。本計畫**刻意偏離**：M1 以純 Kotlin `:multilingual` 模組承載版面與組字演算法、C++ 與 JNI 零改動，目的為保護 `v1.5.77` 上架線的 ABI／延遲／16 KB ELF 對齊；M2 的 `.langpack` **只載詞典、不載版面**，因此 Blueprint「免更新 App 新增外語」的承諾在本計畫範圍內**不兌現**（M3 任何新語言仍需發 APK）。為維持文件唯一真相，合併 M1 前須同步修訂：`MASTER-BLUEPRINT.md` §3.1 #9 與 Stage 3（改寫為「純 Kotlin 模組 ＋ 詞典 langpack」）、`docs/01-PRD` §5（刪除 `libhangul` LGPL 選項，定調自研 BSD/MIT 方案）、`docs/05` 與 `AGENTS.md` 標頭（schema `32 → 33`）。本文件各階段改稱 **里程碑 M0–M3**，以免與 Blueprint Stage 0–3 撞名。

---

## 一、現行架構深度健檢與影響半徑（Blast-Radius Audit）

在動手寫任何一行程式前，針對現行 `v1.5.77` 實際程式碼盤點關鍵耦合點：

| 檢驗項目 | 實測現況 | 潛在風險 | 本計畫防禦策略 |
| :--- | :--- | :--- | :--- |
| **`KeyboardMode` 枚舉耦合** | `KeyboardMode.` 在 [KeyboardWanderImeService.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 出現 **95 處**、[KeyboardCanvasView.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardCanvasView.kt) **19 處**、[LayoutSpec.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/LayoutSpec.kt) **11 處**、[QuickInputLayoutTest.kt](../../android-app/ime/src/test/java/com/keyboardwander/ime/QuickInputLayoutTest.kt) **26 處** | 若每增一語就加一個 `KeyboardMode`（如 `JA`、`KO`、`VI`、`TH`、`MY`、`KM`…），會造成數十處 `when`/`if` 散彈式修改，極易誤傷注音滑打、大千 41 邊界重力、密碼盤或符號返回 | **僅新增單一 `KeyboardMode.ASIAN_LANG`**，內部再委派給獨立模組 `:multilingual` 的 `AsianLanguageId`；未來擴充至 10+ 亞洲語系時，`:ime` 主服務零新增分支 |
| **C++ 核心引擎（`core-engine/`）** | 現行 `FK_ABI_VERSION = 7`、`CompositeLanguageModel` 剛達成 `p99 = 161 µs`（docs/05 Gate 2） 且 `Dict mmap Dirty = 0 KB` | 改動 C++ 引擎或 JNI 符號恐波及注音／拼音延遲、16 KB ELF 對齊或觸發 NDK 雙 ABI 回歸 | **M1 與 M2 均「零改動 C++ 與 JNI」**：純演算法與唯讀 `MappedByteBuffer` 詞庫全數置於純 Kotlin `:multilingual` 模組 |
| **3 行程物理零聯網隔離（Gate 4）** | `:ime` 物理隔離於 `:app-settings` 與 `:offline_ai`；Gate 4C1 掃描 `:ime` / `:core-ffi` / `:ipc-contract` / `:pixel-board`（[app/build.gradle.kts:207–227](../../android-app/app/build.gradle.kts)；類別數為建置期動態值，以 Gate 輸出為準） | 新增模組若未納入 Gate 4C1 掃描，可能形成隔離破口 | 比照 `:pixel-board` 建立獨立純淨模組 **`:multilingual`**，直接加入 [app/build.gradle.kts](../../android-app/app/build.gradle.kts) **Gate 4C1 字節碼白名單掃描** |
| **Direct Boot (`BFU`) / 密碼框 / 裝甲態** | 密碼框強制 `QWERTY_PASSWORD`；BFU 解鎖前不可碰 CE `filesDir` | 外語組字緩衝或外部 `.langpack` 若誤在 BFU 或密碼框啟用，會引發崩潰或個資洩漏 | 密碼框強制鎖定 `QWERTY_PASSWORD`（繞過 `ASIAN_LANG`）；M1 純演算法 100% 支援 BFU；M2 CE `.langpack` 強制 `isUserUnlockedSafe()` 守門，未解鎖自動退回純假名模式 |
| **現有中／英使用者零干擾** | 現行 `[中/En]`（`KeyAction.MODE_TOGGLE_ZH_EN`）在 `LayoutSpec.kt` 7 處、`KeyboardCanvasView.kt` 2 處（:861、:1101）與 `KeyboardWanderImeService.kt:5194` 負責中英秒切 | 若強制把外語塞進預設循環，會拖慢 95% 純中英使用者的打字節奏 | **預設外語清單為空（`enabledAsianLangsCsv = ""`）**：未勾選外語時，`[中/En]` 行為與 `v1.5.77` **位元級完全一致**、`:multilingual` 零實例化（`0 B` RAM、`0 µs` 延遲） |
| **硬編碼 alpha 模式白名單（審查新增）** | [KeyboardWanderImeService.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 內以「逐一列舉全部 alpha 模式」寫死的白名單共 3 處：`onStartInput` 模式推導（:2720–2726）與 `lastAlphaMode` 白名單（:2733–2738）、`MODE_SYMBOLS` 的 `lastAlphaMode` 白名單（:5251–5255）；另快捷片語分組 `activeLangGroup`（:1043–1047）的 `else` 一律視為 `GROUP_ZH_TW`、`isCurrentAlphaEnglish()`（:6610）定義為 `mode == QWERTY_EN` | `ASIAN_LANG` 不在白名單內：**切換輸入框必被重置回中文模式**、**從符號盤返回落到錯誤模式**、韓／日文模式下吐出 `zh_tw` 個人快捷片語；所有以「非英文＝中文」判斷的 `QWERTY_EN` 引用（ImeService 內 24 處）都會把外語誤當中文處理 | 接點清單自 6 處擴至 **ImeService 18 處（見二.1；首輪 12 處，第二輪再補 8 處）**：3 處白名單全數加入 `ASIAN_LANG`；快捷片語於 `ASIAN_LANG` 僅比對 `GROUP_ALL`；`CYCLE_ZH_MODE`（`cycleChineseInputMode()` :6142）明確排除 `ASIAN_LANG`；逐一稽核 `isCurrentAlphaEnglish()` 呼叫端的 else 分支 |
| **學習／預測／翻譯／繁簡副作用（第二輪新增）** | 個人學習 :6962–6965、長按加詞 :6723、下一詞預測 :6048–6055 皆以「`!= QWERTY_EN` 即中文」判斷；`onUpdateSelection` :3068 只認中文組字旗標；`translateModeActive` 53 處；OpenCC 掛在引擎層 | 韓／日文上字**被寫入中文加密詞庫**、跳出中文預測、游標外移時外語組字殘留、日文漢字被繁簡轉換誤轉 | 接點 11–18（二.1）＋「輸出路徑隔離不變式」（5.2）：外語只經 `CommitSink`，永不呼叫 `engine`／`convertText`／`EncryptedUserDb`／`autoDictLearner` |
| **商業開源授權紅線（`AGENTS.md` §4）** | Ad-supported / Tip-Jar 屬商業使用，嚴禁 `GPL` / `LGPL` 靜態連結 / `CC BY-ND` / `NC` | 常見開源韓文 `libhangul`（LGPL）、日文 `Anthy`（GPL）皆違規 | **韓文 2-Set、越南 Telex、泰文 Kedmanee、日文羅馬字全自研純演算法（MIT）**；M2 日文轉漢字僅採 **Google `Mozc` 詞典（`BSD-3-Clause`）**，100% 商業合規 |

---

## 二、整體分層架構設計（Deep-Module Seam）

```mermaid
flowchart LR
    subgraph AppSettings[":app-settings (主設定頁・唯一聯網)"]
        LangUI["多語鍵盤開關與順序設定"]
        PackDL["ManifestUpdater<br/>Ed25519 + ML-DSA-65 + SHA-512 + BLAKE3-512"]
    end

    subgraph IpcContract[":ipc-contract (零聯網契約)"]
        Prefs["KeyboardWanderPrefs v33<br/>enabledAsianLangsCsv<br/>activeAsianLang"]
        Catalog["ExtLanguageCatalog<br/>ID / 顯示名 / FkDictKind 白名單"]
    end

    subgraph Multilingual[":multilingual (新建零依賴純 Kotlin 模組・納 Gate 4C1)"]
        Profile["AsianLanguageId & Profile"]
        Layouts["AsianLayoutBuilder<br/>宣言式鍵位表 (純資料 ExtKeyCell)"]
        Coord["AsianInputCoordinator<br/>統一組字／退格／候選介面"]
        KO["Korean2SetComposer"]
        VI["VietnameseTelexComposer"]
        TH["ThaiKedmaneeDirect"]
        JA["JapaneseRomajiComposer"]
        JaDict["JaKanjiMmapReader<br/>M2: FKDICT01 kind=7<br/>ReadOnly MappedByteBuffer"]
        Coord --> KO
        Coord --> VI
        Coord --> TH
        Coord --> JA
        JA -. "可選掛載" .-> JaDict
    end

    subgraph ImeService[":ime (物理零聯網鍵盤進程)"]
        IME["KeyboardWanderImeService<br/>僅 1 個 KeyboardMode.ASIAN_LANG<br/>18 處接點・每處 1–3 行"]
        Bridge["AsianModeBridge（新・薄轉接層）<br/>CommitSink 輸出隔離 + 執行期熔斷"]
        Reg["OverlayPackMountRegistry（既有）<br/>擴充 langDicts 槽位・CE + 大小界限 + BFU 守門"]
        Canvas["KeyboardCanvasView<br/>完全沿用既有繪製與觸控引擎"]
        CandBar["CandidateBarView<br/>完全沿用既有 220ms 確認動效"]
    end

    LangUI --> Prefs
    PackDL -- "OverlayPackStore 原子寫入 CE filesDir/packs/lang_*.fkdict（.prev 可回滾）" --> Reg
    IME --> Prefs
    IME --> Bridge
    Bridge --> Coord
    Bridge --> Layouts
    Bridge -- "ExtKeyCell → KeySpec" --> Canvas
    Coord --> CandBar
    JaDict --> Reg
```

### 關鍵設計亮點
1. **極小化 `:ime` 接點（第二輪審查後：ImeService 18 處 ＋ CanvasView 2 行 ＋ LayoutSpec 1 處；原估 6 處、首輪 12 處皆為低估）**：
   - 所有外語邏輯集中於 `:ime` 新檔 **`AsianModeBridge`**（見 5.2），ImeService 每個接點僅 1–3 行 `if (mode == KeyboardMode.ASIAN_LANG) { asianBridge.xxx(); return }`。
   - `KeyboardWanderImeService.kt` 僅在以下 18 個明確邊界串接（當且僅當 `mode == KeyboardMode.ASIAN_LANG` 時進入，否則原路徑 **100% 不動**；第 11–18 點為第二輪新增）：
     1. `commitActiveComposingIfAny()`（:6108）：切模式／關鍵盤／開語音／開面板時先送出外語組字緩衝並清空。
     2. `handleKeyTap()`（:5182）之 `CHAR` / `SHIFT` / `BACKSPACE` / `SPACE` / `ENTER`：委派給 `AsianInputCoordinator.onAction(...)` 回傳純資料 `AsianComposeOutcome`（見 1.1，首輪稿的 `ComposerResult` 與 1.1 定義不一致，統一為單一型別）。**此分流必須位於 `when (key.action)` 之前**，避免 ASIAN 按鍵落入 :5543／:5610 的 `engine?.processKey(...)` 中文引擎路徑。
     3. `KeyAction.MODE_TOGGLE_ZH_EN`（:5194–5201）：
        - 未啟用任何外語：維持原本 `中文 ↔ 英文` 兩段秒切。
        - 已啟用外語：短按依使用者勾選清單循環（如 `中文 → 英文 → 日文 → 韓文 → 中文`），**長按 `[中/En]` 彈出直覺語言膠囊選單一鍵直達**（免連按多次）。
     4. `MODE_SYMBOLS` 的 `lastAlphaMode` 白名單（:5251–5255）：**必須把 `ASIAN_LANG` 加入白名單**，`MODE_RETURN_ALPHA`（:5272–5278，`mode = lastAlphaMode`）才能回到原本的 `ASIAN_LANG` 與對應語種。既有白名單未含新模式，不改則從符號盤返回會落到錯誤模式（審查修正：原「透過既有 `lastAlphaMode` 自動返回」不成立）。
     5. `onStartInput()` 模式推導（:2720–2726）與 `lastAlphaMode` 白名單（:2733–2738）：每次切換輸入框都會重算 `mode`，**必須在此讀取 per-app 記憶的 `asianLangId` 還原 `ASIAN_LANG`**（否則切換欄位必被重置回中文）；密碼框／數字框／`isAsciiOnly`（Email／URI）欄位維持強制 `QWERTY_PASSWORD` / `NUMPAD` / `QWERTY_EN` 不變。
     6. 快捷片語分組 `activeLangGroup`（:1043–1047）：現行 `else -> GROUP_ZH_TW` 會讓韓／日文模式吐出中文個人快捷片語，改為 `ASIAN_LANG` 僅比對 `GROUP_ALL`。
     7. `CYCLE_ZH_MODE` → `cycleChineseInputMode()`（:6142）與 `preferredChineseMode()`（:6133）：明確排除 `ASIAN_LANG`，避免外語被捲入中文模式循環。
     8. `handleCandidateSelected(index)`（:5637）：若處於 `ASIAN_LANG`，委派給 `AsianInputCoordinator.selectCandidate(index)` 上字（完全複用既有 `CandidateBarView` 220 ms 動效與震動／音效回饋）。
     9. `syncKeyboardLayout()`（:5758）：`KeyboardMode.ASIAN_LANG` 交由 `:multilingual` 的 `AsianLayoutBuilder.buildRows(activeAsianLang, shiftState, withNumberRow, ...)` 產出零 `:ime` 依賴的純資料 `List<List<ExtKeyCell>>`，再由 `:ime` 的 `AsianModeBridge`／`LayoutSpec` 以 ~20 行轉成標準 `List<List<KeySpec>>` 餵給 `KeyboardCanvasView`（避免 `:multilingual` 反向依賴 `:ime`；自動繼承 26 套主題、單手／浮動模式、4 邊拖拉、圓角、間距、觸覺回饋）。**數字列規則（審查定案）**：`withNumberRow` 由 ImeService 明確傳入——`ja_romaji` / `ko_2set` / `vi_telex` 沿用 `prefs.numberRowEnglish`，`th_kedmanee` 強制 `false`（Kedmanee 本身 4 排，再加數字列會擠成 5 排＋空白列）。
     10. `recordCurrentAppLanguageState()`（:6615）＋ `PerAppInputStateCache`：記錄／還原 `asianLangId`（見下方第 3 點）。
     11. **`onUpdateSelection()`（:3068）**：現行只在 `hasActiveComposing`（中文引擎旗標）時 `finishComposingText()`＋`resetComposition()`；使用者點擊他處移動游標時，外語組字會殘留在錯誤位置。須加 `asianBridge.onCursorMovedAway()`。外語組字狀態**不得共用** `hasActiveComposing`——共用會使 `commitActiveComposingIfAny()`（:6110）把 `KEY_ENTER` 送進中文引擎。
     12. **`onFinishInputView()`（:3036）與 `resetComposition()`（:6418）**：同步呼叫 `asianBridge.reset()`，關鍵盤／換欄位不留外語緩衝。
     13. **`maybeAutoLearnCommittedPhrase()`（:6962–6965）**：現行只排除 `QWERTY_EN`，外語上字若流經此處會被寫入**中文**加密自動學習詞庫。加防禦 guard `mode == ASIAN_LANG → return`（雙保險：bridge 本就不呼叫）。
     14. **長按候選加詞（:6723 `canLearnFromReading`）**：只排除 `QWERTY_EN`；M1 於 `ASIAN_LANG` **停用長按加詞**並提示，避免以中文讀音欄位寫入日／韓文。
     15. **`refreshNextWordPredictions()`（:6048–6055）**：`isNonChineseKeyboard` 不含新模式，且以 `code >= 0x3400` 判定 CJK——**韓文 `U+AC00–D7A3` 與日文漢字皆命中**，韓／日文上字後會跳出中文下一詞預測與「補。」膠囊。`ASIAN_LANG` 須提早 return。
     16. **`KeyAction.TOGGLE_TRAD_SIMP`（:5355）**：`ASIAN_LANG` 下改為 no-op ＋狀態提示；外語輸出**永不**經過 `engine`／`convertText()`，否則日文漢字會被 OpenCC `TW→S` 誤轉。
     17. **離線翻譯模式（`translateModeActive`，ImeService 內 53 處）**：既有 `CHAR`（:5585）在翻譯模式改寫入 `appendToTranslateSource()`。bridge 的唯一輸出口 `CommitSink.emitCommit()` 必須遵守同一規則；M1 不自動切換 `translateSourceLang`（列 M3）。
     18. **`onSecondarySymbol()`（:1249）**：長按次字元的單一拉丁字母目前只在 `QWERTY_EN`／`QWERTY_PASSWORD` 送回 `handleKeyTap()`，其餘直接上屏；越南文／日文羅馬字為拉丁版面，須將 `ASIAN_LANG` 加入條件，讓長按字母進入 composer。
   - **確認不需修改**：像素白板 `isEnglishSpace`（:826，外語模式走中文樣式，純視覺）、英文滑打（:6273 僅 `QWERTY_EN`）、注音滑打（:6252）。
   - `KeyboardCanvasView.kt` 僅需 **2 行白名單補丁**（繪製與觸控引擎 0 改動）：`hasCharAndSpaceRows` 白名單（:621–624）須加入 `ASIAN_LANG`，否則 :644–647 的觸控偏移視覺錨點歸零、空白列漸層關閉，韓／日／越 QWERTY 型版面與 `QWERTY_EN` 觀感不一致；`hasNumRow` 的 `when`（:908–913，目前 `else -> false`）須加入 `ASIAN_LANG` 分支，否則 DevTouchLab 遙測失真。
   - `LayoutSpec.kt:116` 的 `when (mode)` 為窮舉式，新增列舉後由編譯器強制補上 `ASIAN_LANG -> AsianLayoutBuilder...` 分支，屬預期內的必改點。
2. **`KeyboardCanvasView.kt` 繪製與觸控引擎零破壞（僅 2 行白名單補丁，見上）**：
   - `KeyboardMode.ASIAN_LANG` 不觸發注音大千 41 邊界重力（:817 僅限 `DAQIAN_41`）、不觸發英文滑打（:1746 僅限 `QWERTY_EN`）、不觸發注音快滑（:1749–1751 僅限注音模式）；按鍵高度自動沿用既有標準鍵盤比例，數字列依第 9 點規則明確傳入。
3. **跨 App 語言記憶（`perAppLanguageMemory`）安全相容（審查更正）**：
   - 現有機制為 [PerAppInputStateCache.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/PerAppInputStateCache.kt) 的 `AppLanguageState`（**非** `AppLangState`），記錄 `englishMode` / `simplifiedMode` / `styleProfile` 三個欄位；還原路徑 `rememberedAppLang.englishMode → QWERTY_EN，否則 preferredChineseMode()` 會把 `ASIAN_LANG` 一律還原成中文。**必備（非可選）**補一個可空欄位 `asianLangId: String? = null`（純 RAM-only、不落盤、零個資，沿用既有 `eligibleField` 守門：密碼／裝甲態／無痕／數字欄位一律不記），並接入 `onStartInput` 的模式推導（第 5 點），切回 LINE 聊天室自動記住你剛剛在該 App 用韓文或日文。

---

## 三、分階段實施藍圖（嚴格隔離、逐步驗證）

### 里程碑 M0：架構防護與獨立開發分支（上線保護鎖）
- **分支策略**：
  - `main` 維持封測穩定線（`v1.5.77+`），只接緊急修補與正式上架調整。
  - 所有多語開發一律於獨立分支 **`feat/asian-multilingual-stage1`** 進行，絕不污染即將上線的主線。
  - **M0-a～d 行為中性先行項目**（`KeyboardModeTraits`、Gate 4C1 逐模組計數、FKDICT kind 唯一登記表、L1 編譯期旗標）詳見 **5.2**，須於 M1 動工前完成，且可各自獨立 PR。
- **零回歸基準線**：
  - 任何合併回 `main` 前，必須 100% 通過既有的 **263 JVM 單測**（`@Test` 實數；M0 約 +10、M1 新增 60+ 後應 ≥ 333，見 5.4）、`verify_repo_hygiene.py`、`admin-console` 單測、**Gate 4A / 4B / 4C1（含 `:multilingual`）/ 4C2 / 4C3**，以及實機繁中／英文／密碼框／Direct Boot 煙霧測試。

---

### 里程碑 M1：多語底座 ＋ 零詞庫亞洲 4 語核心（`KO` / `VI` / `TH` / `JA-Romaji`）

**目標**：**APK 體積幾乎 +0 MB（< 60 KB bytecode）**、零外部下載即可立刻在鍵盤上直接打出韓文、越南文、泰文、日文平／片假名，並替後續印尼／馬來／菲律賓／緬／高棉／寮文鋪平道路。

#### 1.1 `:multilingual` 核心介面與資料契約
- `AsianLanguageId`（穩定字串 ID，與未來 `.langpack` 通用）：
  - `"ja_romaji"`：日文（羅馬字 → 平／片假名；M2 自動升級漢字）
  - `"ko_2set"`：韓文（2-Set 兩套式）
  - `"vi_telex"`：越南文（QWERTY + Telex）
  - `"th_kedmanee"`：泰文（Kedmanee 4 排＋Shift）
  - *(預留無痛擴充槽位：`"id_ms"` 印尼／馬來、`"tl_ph"` 菲律賓、`"ja_flick"` 日文 12 鍵、`"yue_jyutping"` 粵拼、`"my_mm"` 緬甸、`"km_kh"` 高棉、`"lo_la"` 寮文)*
- `AsianComposer` 介面（純函式／有限狀態機，無任何 Android `Context` 依賴）：
  ```kotlin
  data class AsianComposeOutcome(
      val commitText: String = "",
      val composingText: String = "",
      val candidates: List<String> = emptyList(),
      val handled: Boolean = true,      // false → bridge 執行「外語預設行為」，絕不落回中文引擎
      val resetShift: Boolean = false,  // 單次 Shift 已被消耗（韓文雙子音、越南文大寫）
  )
  ```
  - **`handled = false` 語意（第二輪定案）**：由 `AsianModeBridge` 執行外語預設行為——字元鍵原字上屏、退格 `sendDownUpKeyEvents(KEYCODE_DEL)`（泰文逐 code point 即走此路）；**不得**交回 ImeService 原 `when (key.action)` 路徑。原稿 `consumeBackspace` 與 `handled` 語意重疊，已合併。
  - **空白／Enter 規則（第二輪定案，寫入 `LanguageProfile.spacePolicy`）**：`ko_2set`／`vi_telex`／`th_kedmanee` 空白＝送出組字＋半形空白；`ja_romaji` 有組字時空白＝送出候選第 1 位且**不補空白**，無組字時輸出半形空白。Enter 有組字時只送出組字不換行，無組字時走既有 Enter 行為。

#### 1.2 四大語言核心規格（純演算法・商業 MIT 自研）
1. **韓文 2-Set 兩套式（`Korean2SetComposer`）**
   - 鍵位：標準韓國 KS X 5002 2-Set（3 排字母鍵＋Shift 支援雙子音 `ㅃ ㅉ ㄸ ㄲ ㅆ` 與複合母音 `ㅒ ㅖ`）。
   - 即時組合演算法：Unicode Hangul Syllables 公式 `0xAC00 + (L * 21 + V) * 28 + T`，完整支援 11 組複合母音（如 `ㅗ+ㅏ→ㅘ`、`ㅜ+ㅓ→ㅝ`、`ㅡ+ㅣ→ㅢ`）與 11 組雙終聲（如 `ㄱ+ㅅ→ㄳ`、`ㄹ+ㄱ→ㄺ`、`ㅂ+ㅅ→ㅄ`）。
   - **自動連音拆解（必備手感）**：輸入終聲後若緊接母音（例如 `ㅎ+ㅏ+ㄴ` 再按 `ㅏ`），自動送出 `하` 並把 `ㄴ` 移作下字初聲組成 `나`（`하나`）；若雙終聲後接母音（如 `닭 + ㅣ`），自動拆成 `달` + `기`（`달기`）。
   - **智慧退格拆字**：組字中按退格不是刪掉整字，而是依「雙終聲 → 終聲 → 複合母音 → 母音 → 初聲」逐層還原。
   - **中間態顯示（第三輪修正定案）**：composer 內部只保存 jamo 狀態，`composingText` 依狀態輸出——**僅初聲 → 單一 Hangul Compatibility Jamo（`U+3131` `ㄱ` .. `U+314E` `ㅎ`，1 個 UTF-16 code unit）**（比照 Android Gboard／Samsung 標準行為，確保 `ㅋㅋㅋ`／`ㅎㅎ`、複製搜尋與退格長度皆無不可見填充符 `U+1160` 污染）；初聲＋中聲 → 完整音節 `0xAC00 + (L*21 + V)*28`；含終聲 → 完整音節含 `T`。退格永遠作用於 jamo 狀態而非字串，確保 `setComposingText` 渲染、游標與退格三者一致。
2. **越南文 Telex（`VietnameseTelexComposer`）**
   - 鍵位：直接沿用標準英文 QWERTY（支援 Shift 大小寫，零學習門檻）。
   - 詞緩衝規則（每字單詞即時重算，空白／標點送出）：
     - 字母修飾：`aa→â`、`aw→ă`、`ee→ê`、`oo→ô`、`ow→ơ`、`uw→ư`、`w→ư`（孤立或字首後）、`dd→đ`。
     - 5 聲調鍵：`s`（銳音 `´`）、`f`（玄音 `` ` ``）、`r`（問音 `̉`）、`x`（跌音 `̃`）、`j`（重音 `̣`）、`z`（清除聲調）。
     - **標準越南語聲調落點規則**：優先標於帶帽母音（`ê/ơ/â/ă/ô/ư`），再依雙母音／三母音規則（如 `oa/oe/uy` 與尾輔音有無決定主母音位置，例 `tiếng`、`người`）。**`oa/oe/uy` 聲調位置預設採教科書（新式）規則：聲調落在後一個母音（如 `hoà`）**（審查定案；舊式 `hòa` 不另提供設定，避免 UI 膨脹）。
     - **雙鍵／三鍵還原防誤觸（審查修正範例）**：聲調鍵連按兩次自動去調並保留兩個字母（`pa → pá → pass`）；母音修飾鍵連按三次還原（`bo → bô → boo`，因此打 `book` 需輸入 **`boook`**，原稿範例 `bo → bô → book` 少了一鍵）；`dd → đ` 後再按一次 `d` 還原為 `add`（`ddd → add`）。標準 Telex **未**定義 `ddd` 還原，本計畫為通過 `address` 測試案例**明確採用**此非標準規則。注意：Telex 本質上與 `dd`/`aa`/`oo`/`ee` 開頭的英文單字衝突，「打英文」的正解仍是切 `QWERTY_EN`，本機制僅為防誤觸，**不對外宣稱可在越南文模式流暢打英文**。
3. **泰文 Kedmanee（`ThaiKedmaneeLayout`）**
   - 鍵位：標準泰國 TIS 820-2538 Kedmanee **4 排鍵位**（第 1 排含泰文子音／數字，第 2–4 排完整覆蓋 44 子音、母音與 4 聲調符號 `่ ้ ๊ ๋`＋Shift 層完整次字元）。
   - 無需選字詞庫、直接按鍵即出字；因泰文 4 排按鍵較密（11–12 鍵/排），於 `LayoutSpec` / `AsianLayoutBuilder` 自動沿用類似大千 41 鍵的緊湊字型縮放比例確保不裁切。**數字列強制關閉**（審查定案，見二.1 第 9 點）。退格不經 composer、交由系統逐 code point 刪除（先刪組合母音／聲調符號再刪子音），符合泰文鍵盤慣例。
4. **日文羅馬字轉假名（`JapaneseRomajiComposer`）**
   - 鍵位：標準英文 QWERTY；主層標點僅 `,`→`、`、`.`→`。`，`'` 保留原樣（供 `n'` 撥音）；`-`→`ー`（長音符）提供**主層快速下滑／長按入口**（例如 `.` 或 `P` 鍵下滑／長按）並同步存在於符號層，`「`/`」` 放符號層／長按，不佔手機主層鍵格（避免每次打 `ラーメン`、`コーヒー` 都得切換符號盤）。
   - 完整羅馬字轉換表（Hepburn ＋ 訓令式相容）：`si/shi→し`、`ti/chi→ち`、`tu/tsu→つ`、`hu/fu→ふ`、`zi/ji→じ`、`di→ぢ`、`du→づ`；拗音 `kya/gya/sha/sya/ja/zya/cha/tya/nya/hya/bya/pya/mya/rya`；外來語小假名 `fa/fi/fe/fo`、`thi→ティ`、`dhi→ディ`、`va/vi/vu/ve/vo`、`xa/la→ぁ`（`xi/li` 等同規則）、`xtu/ltu→っ`。**`ti`/`di` 衝突已定案（審查修正）**：採 MS-IME 慣例——`ti→ち`、`di→ぢ`（訓令式優先），外來語音改用 `thi→ティ`、`dhi→ディ`；原稿同時列 `ti→ち` 與 `ti→ティ` 屬矛盾，且完全未列 `ぢ`。
   - 促音（`kk→っk`、`tt→っt`、`ss→っs` 等雙輔音自動插 `っ`）與撥音（`nn→ん`、`n'`→`ん`、`n` 後接非母音非 `y` 自動轉 `ん`，如 `nihon` + 空白 → `にほん`）。
   - **候選列即時切換**：輸入假名時，候選列第 1–3 位即時提供 `[平假名, 片假名, 原羅馬字]`（例如打 `ramen` → `らめん / ラメン / ramen`，打 `raamen` → `らあめん / ラアメン / raamen`，打 **`ra-men`** → **`らーめん / ラーメン / ra-men`**；打 `arigatou` → `ありがとう / アリガトウ / arigatou`），點選即可上字，M2 掛載詞庫後漢字自動排進候選列！

#### 1.3 設定頁與使用者設定（`Prefs schema 32 → 33`）
- [KeyboardWanderPrefs.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt) 新增 2 個純字串欄位（預設空字串，舊版自動遷移零破壞）：
  - `enabledAsianLangsCsv: String = ""`（白名單驗證，如 `"ja_romaji,ko_2set,vi_telex,th_kedmanee"`）
  - `activeAsianLang: String = ""`（上次使用的外語 ID）
  - **遷移與守門（審查補充）**：`CURRENT_SCHEMA_VERSION` 32 → 33 僅新增欄位、無破壞性遷移（降級回 `v1.5.77` 時舊版忽略未知欄位，安全）。**必須同步更新 [KeyboardWanderIpcUnitTest.kt:843](../../android-app/ipc-contract/src/test/java/com/keyboardwander/ipc/KeyboardWanderIpcUnitTest.kt) 硬編碼的 `assertEquals(32, …)`**，以及 `docs/05`／`AGENTS.md` 標頭的基準版本。白名單驗證：比照既有 [TranslateLanguageCatalog.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/TranslateLanguageCatalog.kt)，於 `:ipc-contract` 新增極輕量 `ExtLanguageCatalog`（只含 ID／顯示名／`FkDictKind`），`KeyboardWanderPrefs` 僅保留已登記於 `ExtLanguageCatalog` 的 ID，其餘靜默丟棄；`activeAsianLang` 不在清單內時自動清空並回到純中／英模式（並於單測斷言 `LanguageRegistry.allIds == ExtLanguageCatalog.SUPPORTED_IDS`，確保 `:ipc-contract` 不反向依賴 `:multilingual`）。
- 設定頁「進階 → 多國語言鍵盤（亞洲語系）」提供純勾選清單（含試用說明與各語種鍵位簡介），勾選即時透過 `updateAtomic` 生效；取消全部勾選即刻回到純中／英模式。

#### 1.4 里程碑 M1 測試矩陣
- `:multilingual` 新增至少 **60+ 條純 JVM 單元測試**：
  - 韓文：初／中／終聲合成、複合母音、雙終聲連音拆解、逐層退格、Shift 雙子音。
  - 越南文：全部母音修飾＋5 聲調＋`z` 去調、大小寫保留、標準聲調落點、雙鍵還原英文單字（`book`, `pass`, `good`, `free`, `address`）。
  - 泰文：Kedmanee Unshifted / Shifted 全鍵位映射完整性與無空鍵驗證。
  - 日文：清音／濁音／半濁音／拗音／促音／撥音／長音／平片假名切換與退格。
  - 整合防呆：空外語清單下 `[中/En]` 行為 100% 不變、密碼框強制 `QWERTY_PASSWORD`、BFU 下不碰 CE 儲存。
  - **`AsianModeBridgeTest`（第二輪新增）**：以假 `CommitSink` 驗證——游標外移即重置、翻譯模式改寫入翻譯來源、composer 拋例外觸發熔斷並退回中文、上字後**不**呼叫學習／預測／OpenCC 介面。
  - **`KeyboardModeTraitsTest`（M0-a）**：既有 11 個模式的特性真值表與 `v1.5.77` 行為逐格相同。

---

### 里程碑 M2：日文假名轉漢字離線詞庫（BSD-3-Clause `Mozc` → 雙簽 `.langpack`）

**目標**：在不增大主 App 體積、不更動 C++ ABI、100% 遵守商業開源授權前提下，讓日文具備實用的**「平假名 → 漢字／片假名／常用詞」離線整詞選字**。

#### 2.1 商業合規詞源與建置管線（離線編譯）
- **詞源**：Google **`Mozc`** 系統詞典（`data/dictionary_oss/dictionary00.txt`～`dictionary09.txt`，**`BSD-3-Clause`**，明確列入 [AGENTS.md](../../AGENTS.md) §4 商業白名單）。
- **建置腳本**：新增離線 Python 工具 `lexicon-pipeline/build_ja_langpack.py`：
  - 篩選常用高頻詞條（依 Mozc cost **升冪**——Mozc cost 愈低愈常用；精簡版前 80,000–120,000 詞條，體積僅約 **3–5 MB**，遠小於動輒 30 MB 的肥大字典）。「覆蓋 98%+」為估算值，**以 M2 驗收時的語料抽樣實測為準，不列為硬指標**。build script 必須（審查補充）：(a) assert 來源檔含 `BSD-3-Clause` 授權標頭，且僅取 `dictionary_oss/dictionary00–09.txt`（`name_entries` / `dictionary_imported_*` 一律不取）；(b) 過濾註解欄含拼字矯正（`スペル訂正`）條目與活用形展開，僅收錄原型詞；(c) 於 M0-c 新建的**唯一** kind 登記表 `lexicon-pipeline/fkdict_kinds.py` 登記 `7 (JA_KANJI)`（第二輪更正：現況 kind 1–6 分散於 `compile_fkdict.py`／`build_pinyin_dict.py`／`build_overlay_fkdict.py`／`build_ngram_fkdict.py` 4 支腳本，`compile_fkdict.py` 檔頭只列 `1|2`，只改它擋不住撞號）。
  - 產出純數據零拷貝二進位檔 **`ja_mozc_v1.fkdict`**（沿用既有 `FKDICT01` 64-byte header，指定 **`kind = 7` `JaKanjiDict`**）：
    - `table0`：依平假名 UTF-8 字典序排序的索引表 `(reading_off, reading_len, entry_start, entry_count)`，供 `O(log N)` 二分搜尋。
    - `table1`：各讀音下依 Mozc cost 升序排列的候選詞陣列 `(surface_off, surface_len, cost_u16)`。
    - `strpool`：緊湊 UTF-8 字串池。
  - 產出物透過既有離線 **`fk_signer`** 簽發 **`Ed25519 + NIST ML-DSA-65`** 雙簽章並附 **`SHA-512 + BLAKE3-512`** 雙雜湊，託管至既有 Cloudflare R2 `keyboardwander-packs`。
  - 同步更新 `THIRD_PARTY_LICENSES.md` 與 3 份 `THIRD-PARTY-NOTICES.txt`（載明 Google `Mozc` BSD-3-Clause 授權聲明）。

#### 2.2 下載、驗簽與掛載流程（100% 複用既有抗量子管線）
1. **下載（僅限 `:app-settings`）**：
   - 於設定頁「多國語言鍵盤」日文項目旁顯示 **「下載日文漢字詞庫 (~4 MB · BSD-3-Clause)」**。
   - 沿用 [ManifestUpdater.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/ManifestUpdater.kt) 既有 `verifySignedEnvelope()`（雙簽）＋ `SHA-512` ＋ `BLAKE3-512` 雙雜湊驗證，通過後交由**既有** [OverlayPackStore.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/OverlayPackStore.kt) 原子寫入 CE `filesDir/packs/lang_ja_kanji.fkdict`（沿用既有 `packs/` 目錄、`.meta` 側車與 `.prev` 一鍵回滾，不另建 `langpacks/`；失敗即清暫存，絕不留殘檔）。**實碼必改點（第三輪補註）**：`OverlayPackStore.kt:44` 的 `ALLOWED_TARGET_NAME_REGEX` 須擴充允許 `lang_[a-z0-9_]{1,32}\.fkdict`，且 `inspectFkDict()`／`targetNameForPack()` 須放行 `KIND_JA_KANJI = 7`。
2. **唯讀掛載（`:multilingual` in `:ime`）**：
   - 路徑解析交由**既有** [OverlayPackMountRegistry.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/OverlayPackMountRegistry.kt)（擴充 `MountPlan.langDicts: Map<String, File>`，沿用其 64 B–32 MB 大小界限，**且 `computeStamp()`（:64）必須納入 `langDicts`** 才觸發安裝／回滾熱重載），不另建 `AsianLangPackRegistry`。
   - `JaKanjiMmapReader` 僅於 `isUserUnlockedSafe() == true` 且開啟日文模式時以 `FileChannel.map(FileChannel.MapMode.READ_ONLY)` 掛載（背景 `ioExecutor` 載入，UI 執行緒零磁碟 I/O）。查詢結果帶 `composeGeneration` 序號回主執行緒，序號不符即丟棄（比照語音 `bindGeneration` 防過期回寫）。
   - 查詢流程：使用者輸入 `nihongo` → `JapaneseRomajiComposer` 產出平假名 `にほんご` → `JaKanjiMmapReader.lookup("にほんご", limit = 12)` + 前綴補全 → 候選列即時呈現 **`日本語 / にほんご / ニホンゴ`**，且支援長詞前綴漸進補全（打 `ariga` 即提示 `ありがとう / 有難う`）。
   - 記憶體水位：走 OS 唯讀 page cache，`:ime` Dirty RAM 增量 **< 256 KB**。
   - **掛載時完整性校驗（審查定義）**：比照現行 FKDICT 掛載慣例（`core-engine/src/fkdict_reader.hpp` 的 `validateFkDictHeader`），`JaKanjiMmapReader` 於 `map` 後驗證 magic `FKDICT01`、`kind == 7`、各 section 偏移與長度皆落在檔案大小內、字串池 UTF-8 合法，並套用 `OverlayPackMountRegistry` 既有大小界限。現行 `:ime` 側**沒有** BLAKE3／SHA-512 重算路徑（僅 `:app-settings` 下載時驗簽），M2 沿用「下載時雙簽＋雜湊、掛載時結構校驗」的既有做法，不替鍵盤行程新增雜湊依賴。
   - **Fail-Open 優雅降級**：未下載詞庫、BFU 鎖屏解鎖前、或上述掛載校驗失敗時，日文模式自動退回純假名／片假名候選，**絕不崩潰或卡頓**。

---

### 里程碑 M3：未來亞洲語系無痛擴張路線（底座完成後的純資料增量；仍需發 APK，不熱掛載版面）

M1 底座完成後，後續擴充其他主流亞洲語系皆不需要再改 `:ime` 核心：
1. **立即零詞庫擴充**：**印尼文／馬來文／菲律賓文**（拉丁 QWERTY，只需加 1 筆 `AsianLanguageId` 與標籤）、**緬甸文 / 高棉文 / 寮文**（各補 1 份宣言式鍵位表 JSON/Kotlin，零演算法）。
2. **進階輸入方式**：**日文 12 鍵 Flick**（類手機 50 音 12 宮格，複用既有方向滑動判定與 `JaKanjiMmapReader`）、**粵語粵拼（Jyutping）**（MIT/Unicode 詞表編譯為 `FKDICT01` 同格式，獨立 `kind = 8`，與 M2 的 `kind = 7 (JA_KANJI)` 區隔）。
3. **南亞／西亞（若有需求）**：印地文（InScript）與阿拉伯文（須獨立安排 RTL 游標與雙向排版專項測試）。

---

## 四、檔案異動預估清冊（供審查影響範圍）

### 里程碑 M1 預估異動
- **新增模組（零影響既有程式）**：
  - `android-app/multilingual/build.gradle.kts`（比照 `:pixel-board` 維持零外部依賴葉節點模組）
  - `android-app/multilingual/src/main/java/com/keyboardwander/multilingual/`
    - `AsianLanguageId.kt`
    - `ExtKeyCell.kt`（零 `:ime` 依賴純資料鍵格模型）
    - `AsianComposer.kt`
    - `Korean2SetComposer.kt`
    - `VietnameseTelexComposer.kt`
    - `ThaiKedmaneeLayout.kt`
    - `JapaneseRomajiComposer.kt`
    - `AsianInputCoordinator.kt`
    - `LanguageProfile.kt` / `LanguageRegistry.kt`（宣告式語言描述與顯式註冊清單，見 5.3）
  - `android-app/multilingual/src/test/java/com/keyboardwander/multilingual/`（60+ 純 JVM 測試）
  - `android-app/ime/.../AsianModeBridge.kt`（`:ime` 薄轉接層：`ExtKeyCell → KeySpec` 轉換、`CommitSink` 輸出隔離＋熔斷；含 `AsianModeBridgeTest` 與 `LanguageRegistry == ExtLanguageCatalog` 一致性測試）
- **M0 先行（行為中性，可獨立 PR）**：
  - `LayoutSpec.kt` 新增 `KeyboardModeTraits`，ImeService 的 3 處白名單、:5200–5201、:6048–6049、:6964 改為特性查詢（`KeyboardModeTraitsTest`）
  - `android-app/app/build.gradle.kts` Gate 4C1 改為逐模組計數（見 M0-b）
  - `lexicon-pipeline/fkdict_kinds.py`（FKDICT kind 唯一登記表）＋ 4 支建置腳本改引用
  - `android-app/gradle.properties` `kw.multilingual=false` ＋ `android-app/ipc-contract/build.gradle.kts` 開啟 `buildFeatures { buildConfig = true }`（或 Gradle 任務產生 `KwFeatureFlags.kt`，L1 編譯期熔斷）
- **最小化既有檔案接點（M1）**：
  - `android-app/settings.gradle.kts`、`android-app/ime/build.gradle.kts`、`android-app/app/build.gradle.kts`（納入 `:multilingual` 並加入 **Gate 4C1 掃描**）
  - `android-app/ipc-contract/.../ExtLanguageCatalog.kt`（輕量 ID／顯示名／`FkDictKind` 白名單，與 `TranslateLanguageCatalog` 同層）
  - `android-app/ipc-contract/.../KeyboardWanderPrefs.kt`（schema `32 → 33`，新增 `enabledAsianLangsCsv` / `activeAsianLang`，預設空字串）
  - `android-app/ime/.../LayoutSpec.kt`（新增 1 個 `KeyboardMode.ASIAN_LANG` + 委派呼叫）
  - `android-app/ime/.../KeyboardWanderImeService.kt`（18 處接點，見二.1；僅於 `mode == KeyboardMode.ASIAN_LANG` 或白名單補丁處生效）
  - `android-app/ime/.../DiagnosticsRingBuffer.kt`（新增 `EVT_ASIAN_FUSE = 400`，僅錯誤碼與語言序號，零文字）
  - `android-app/ime/.../KeyboardCanvasView.kt`（僅 2 行白名單補丁：`hasCharAndSpaceRows` :621–624、`hasNumRow` :908–913）
  - `android-app/ime/.../PerAppInputStateCache.kt`（`AppLanguageState` 新增 `asianLangId: String? = null`，RAM-only）
  - `android-app/ipc-contract/src/test/.../KeyboardWanderIpcUnitTest.kt`（:843 硬編碼 schema `32` → `33`）
  - `android-app/app-settings/.../AsianLanguagesSection.kt`（新增設定卡片，掛入進階設定）
  - 文件同步（合併 M1 前，見「與 MASTER-BLUEPRINT 之差異聲明」）：`MASTER-BLUEPRINT.md` §3.1 #9 與 Stage 3、`docs/01-PRD` §5（刪 `libhangul` LGPL 選項）、`docs/05` 與 `AGENTS.md` 標頭（schema 33）
- **絕對不碰的檔案（M1）**：
  - `core-engine/**`（C++ 核心 0 改動）
  - `android-app/offline_ai/**`（語音／手寫／翻譯 0 改動）
  - `android-app/pixel-board/**`（像素白板 0 改動）
  - `KeyboardCanvasView.kt` 的繪製／觸控／手勢引擎函式（僅允許上述 2 行白名單補丁）

### 里程碑 M2 預估異動（複用既有管線）
- `android-app/app-settings/.../OverlayPackStore.kt`（擴充 `ALLOWED_TARGET_NAME_REGEX` 允許 `lang_*.fkdict`、`inspectFkDict()`／`targetNameForPack()` 支援 `kind = 7`）
- `android-app/ime/.../OverlayPackMountRegistry.kt`（擴充 `MountPlan.langDicts` 並於 `computeStamp()` 納入變更指紋）
- `android-app/multilingual/.../JaKanjiMmapReader.kt`（唯讀 `MappedByteBuffer` 查詢＋結構校驗＋`composeGeneration` 過期丟棄）
- `lexicon-pipeline/build_ja_langpack.py`（BSD-3-Clause Google `Mozc` 離線編譯為 `FKDICT01 kind=7`）
- 授權聲明同步 4 份：`THIRD_PARTY_LICENSES.md` 與 3 份 `THIRD-PARTY-NOTICES.txt`

---

## 五、全盤影響評估、安全整合與擴容設計（第二輪審查新增）

### 5.1 子系統影響分級（依 `v1.5.77` 實碼）

| 子系統 | 影響（未防護 → 防護後） | 依據 | 防護 |
| :--- | :--- | :--- | :--- |
| C++ 核心／JNI／ABI v7／16 KB ELF | 無 → 無 | M1／M2 不觸及 `core-engine/`、`:core-ffi` | Gate 4C2／4C3 照跑 |
| 注音／拼音／筆畫／大千重力／中英滑打 | 中 → 極低 | 只經 3 處白名單與 `handleKeyTap()` 首行分流；Canvas :817／:1746／:1749 僅限既有模式 | M0-a 真值表回歸測試 |
| 英文 `QWERTY_EN`／自動校正／滑打 | 無 → 無 | 外語不經 `FLAG_ENGLISH_MODE` 路徑 | — |
| 密碼框／數字框／裝甲態／BFU | 低 → 無 | `onStartInput` :2721–2723 優先序不變；Prefs 存 DE（`deFilesDir()` :451–452），M1 於 BFU 可用 | 既有守門 |
| **個人學習／加密詞庫／下一詞預測** | **高 → 無** | :6962–6965、:6723、:6048–6055 皆「`!= QWERTY_EN` 即中文」；Hangul 與漢字皆 `>= 0x3400` | 接點 13–15 ＋ 輸出隔離不變式 |
| 組字生命週期 | 中 → 低 | :3068／:3036／:6418 只認中文 `hasActiveComposing` | 接點 11–12；外語用獨立狀態 |
| 離線翻譯 | 中 → 低 | `translateModeActive` 53 處 | 接點 17 |
| OpenCC 繁簡 | 中 → 無 | 引擎層 `setOpenCcMode()` :2718 | 接點 16 |
| 語音／手寫 | 低 → 低 | 仍為中文模型；開啟前先 `commitActiveComposingIfAny()` | 接點 1；語言跟隨列 M3 |
| 像素白板 | 低 → 低 | :826 走中文樣式；日文漢字可能命中關鍵字尾綴 | 接受（純視覺） |
| 每 App 記憶 | 中 → 無 | 還原路徑一律回中文 | 接點 5、10 |
| Prefs／加密備份 | 低 → 低 | `Properties` 格式未知鍵忽略；舊版 `updateAtomic` 重寫會丟棄新鍵（降級＝設定遺失、不崩潰）；`.keyboardwanderbak` 以 `prefsProperties` 整包攜帶（[KeyboardWanderBackupCodec.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderBackupCodec.kt) :42／:62） | 1.3 白名單驗證同樣套用於備份匯入 |
| DevTouchLab | 低 → 低 | `mode.name`（Canvas :939／:966）；`DevTouchLabAnalyzer` :288 字串比對，未知模式視為非注音 | 接受；遙測不含 langId |
| **Gate 4C1** | **中（流程風險）→ 無** | 掃描根不存在即 `continue`（:231），只驗全域 `scannedCount > 0`（:240）。若 `:multilingual` 誤建為 `kotlin("jvm")` 模組，類別在 `build/classes/kotlin/main`，**完全不被掃描卻照樣 PASS** | M0-b |
| Gate 4B | 無 | banned 子字串不命中 `multilingual` | 無需改 |
| 系統 IME subtype | 無 | `method.xml` 未宣告 subtype | M1 不新增（避免改動系統輸入法選單），列 M3 |

### 5.2 安全整合機制
1. **單一轉接層 `AsianModeBridge`（`:ime`）**：外語狀態、composer 呼叫、輸出全部集中於此；ImeService diff 維持每處 1–3 行。bridge 於首次進入 `ASIAN_LANG` 才建立，空清單下 0 實例。
2. **輸出路徑隔離不變式**（單測＋審查清單雙守門）：外語輸出只能經 `CommitSink`（`emitCommit`／`setComposing`／`finishComposing`／`setCandidates`，翻譯模式自動改寫入翻譯來源）；**嚴禁**呼叫 `engine?.*`、`convertText()`、`EncryptedUserDb`、`autoDictLearner`、`refreshNextWordPredictions()`。
3. **三層熔斷**：
   - **L1 編譯期**：`gradle.properties` 的 `kw.multilingual`（`main` 預設 `false`）產生 `KwFeatureFlags.MULTILINGUAL`；`false` 時設定頁隱藏、`enabledAsianLangsCsv` 一律視為空。M1 因此可**提早合併 `main` 而對使用者零可見變化**，上架穩定後於新 versionCode 打開。
   - **L2 使用者**：預設空清單（既有設計）。
   - **L3 執行期自動熔斷**：bridge 對 composer 的呼叫全包 `runCatching`；例外時送出已組字純文字、重置、退回 `preferredChineseMode()`，並 `diag.record(EVT_ASIAN_FUSE, arg0 = 語言序號)`（零文字）。同一 IME session 累計 3 次即停用本 session 的外語模式（RAM-only，不寫檔）。
4. **執行緒模型**：composer 只在主執行緒執行（無鎖）；M2 詞典查詢在 `ioExecutor`，以 `composeGeneration` 丟棄過期結果。
5. **ART／JVM 一致性**：composer 禁用 `Regex`（docs/05 §9.1 `(?U)` 鐵律）；越南文聲調用**預組合查表**而非 `java.text.Normalizer`，避免 JVM 與 ART 的 ICU 版本差異造成單測綠、實機錯；`LanguageRegistry` 用顯式清單註冊，不用反射／`ServiceLoader`（R8 安全）。
6. **分支與回滾**：M0-a～d 皆行為中性、可各自獨立 PR；M1 受 L1 旗標保護；回滾＝關旗標發版或 revert merge commit（schema 僅加欄位、C++ 零改動，無資料遷移風險）。

#### M0 先行項目（第二輪新增，於 M1 前完成）
- **M0-a `KeyboardModeTraits`（行為中性重構）**：於 `LayoutSpec.kt` 為每個 `KeyboardMode` 宣告特性（`remembersAsAlpha`、`isChineseIme`、`togglesToEnglish`、`nonChineseForPrediction`、`allowsAutoLearn`），取代 ImeService 中散落的「列舉白名單」與「`else` 即中文」判斷。真值表**必須逐格重現 `v1.5.77` 現況**（例如 :6048 的 `isNonChineseKeyboard` 只含 `QWERTY_EN`／`QWERTY_PASSWORD`／`NUMPAD`，符號盤目前視為中文，照舊保留）。注意 :5605 與 :6252 的 `isZhuyinMode` 成員不同（後者不含 3×4，因注音滑打不支援），**不得合併**。新增模式時只需宣告特性，編譯器即提示補齊。
- **M0-b Gate 4C1 逐模組計數**：`scanRoots` 改為 `Map<模組, 路徑>`，每個模組 `require(count > 0)`；`:multilingual` 必須是 `com.android.library`（複製 `:pixel-board` 模板，AGP 內建 Kotlin，符合 docs/05 A5 鐵律）。同步更正 docs/05 :368 Gate 4C1 敘述（目前只列 3 個模組，漏了 `:pixel-board`）。
- **M0-c FKDICT kind 唯一登記表**：`lexicon-pipeline/fkdict_kinds.py` 為唯一真相，4 支建置腳本改為引用；Kotlin 端 `FkDictKind` 常數與一支唯一性測試。預留 `7 JA_KANJI`、`8 YUE_JYUTPING`、`9–15` 外語保留。
- **M0-d L1 編譯期旗標**：於 `android-app/gradle.properties` 新增 `kw.multilingual=false`，並於 `android-app/ipc-contract/build.gradle.kts` 開啟 `buildFeatures { buildConfig = true }`（AGP 9.5.3 預設關閉）或以 Gradle 任務產生 `KwFeatureFlags.kt`，詳見上方第 3 點。

### 5.3 擴容設計（新增語言＝資料＋測試，`:ime` 零改動）
1. **`LanguageProfile` 宣告式描述**（`:multilingual`）：`id`（BCP-47 語言前綴＋輸入法，如 `ja_romaji`）、顯示名、文字系統、`layoutFactory`（產出純資料 `ExtKeyCell`）、`composerFactory`（`null`＝直接上字，如泰／緬／高棉）、`numberRowPolicy`（`FOLLOW_EN`／`FORCE_OFF`）、`spacePolicy`、標點對照表、`dictSlot`（kind＋pack id，可空）、`isRtl`（預設 `false`；`true` 必須附專項測試才可註冊）。`LanguageRegistry` 為 `:multilingual` 唯一註冊點；`:ipc-contract` 的 `ExtLanguageCatalog` 僅保留輕量 ID／顯示名／`FkDictKind` 供 `KeyboardWanderPrefs` 驗證（避免 `:ipc-contract` 反向依賴 `:multilingual`），由單測強制斷言兩者 ID 集合一致。
2. **詞典槽位泛化**：`filesDir/packs/lang_<langId>.fkdict` ＋ `OverlayPackMountRegistry.langDicts`；新語言的詞典只需新 pack＋一筆 `dictSlot`。
3. **模式特性表**（M0-a）讓未來任何新模式（含 `ja_flick`）都不必再翻 ImeService 找白名單。
4. **命名**：M3 已含印地文／阿拉伯文，`ASIAN_LANG`／`AsianLanguageId` 名不符實；建議開工時一次更名為 `EXT_LANG`／`ExtLanguageId`（見第六章決策 4，程式碼尚未存在，更名成本為零）。
5. **刻意不在本計畫做**（保留介面、不實作）：系統 IME subtype／`hintLocales` 自動切語、翻譯來源跟隨外語、語音／手寫語言跟隨、Blueprint 的版面熱掛載（需把版面改成簽章資料，另案評估）。

### 5.4 驗收補充
- **自動化**：既有 263 → M0 約 +10（真值表、kind 唯一性、Gate 逐模組）→ M1 ≥ 333；`:multilingual:testDebugUnitTest` 併入 docs/05 §9.2 第 1 條指令。
- **實機冒煙（新增 5 情境）**：① 中文打字中途切韓文再切回，中文學習與預測不受影響；② 韓／日文上字後候選列**不**出現中文下一詞或「補。」；③ 外語組字中點擊他處移動游標，無殘留底線字；④ 日文模式開啟離線翻譯，字元進入翻譯來源；⑤ 密碼框／BFU 重開機未解鎖下，外語模式不可進入或僅純演算法可用。

---

## 六、開工前請確認的產品決策

為確保做出來完全符合你的操作直覺，開工前請幫我拍板這 4 點（目前皆已列出推薦預設）：

1. **多語切換操作方式**：
   - **（推薦）預設空清單（零干擾）＋ 勾選外語後：`[中/En]` 短按輪換啟用語言、長按彈出語言清單直選**（中英用戶零學習成本，多語用戶單手秒切）。
   - 或者：工具列另外加一顆獨立的地球切換鍵。
2. **日文首波鍵盤形式**：
   - **（推薦）先做「羅馬字 QWERTY」**（上手快、免畫全新 12 宮格），**日文 12 鍵 Flick** 放進 M3。
   - 或者：M1 同時做羅馬字＋12 鍵 Flick（工期較長）。
3. **開工時機**：
   - **（推薦）等 `v1.5.77` 正式上線穩定後，立刻於獨立分支 `feat/asian-multilingual-stage1` 動工**（完全不干擾這波上架審查）。
   - 或者：現在就開獨立分支先把 M1 寫完並跑完測試，等上架穩了再合併。
   - （第二輪補充）有了 L1 編譯期旗標後，第三種選項可行：M0-a～d 行為中性、可先合併 `main`；M1 以旗標關閉狀態合併，上架穩定後再打開。
4. **命名（第二輪新增）**：
   - **（推薦）更名為 `KeyboardMode.EXT_LANG`／`ExtLanguageId`**（涵蓋 M3 的印地文／阿拉伯文，程式碼尚未存在，零成本）。
   - 或者：維持 `ASIAN_LANG`（M3 若加入非亞洲語系再更名）。
