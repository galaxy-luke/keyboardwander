# 亞洲多國語言鍵盤架構計畫書與零回歸防護設計（Stage 1 + Stage 2）

> **文件狀態**：設計審查草案（尚未更動任何線上程式碼）  
> **基準版本**：`v1.5.77 / versionCode 156 / Prefs schema 32 / C++ ABI v7`  
> **核心原則**：**絕對不破壞現行準備正式上架之繁中／簡中／英文／語音／手寫／翻譯／抗量子系統**；以獨立隔離模組、預設關閉零負擔、獨立開發分支與完整 Gate 4 守門推進。

---

## 一、現行架構深度健檢與影響半徑（Blast-Radius Audit）

在動手寫任何一行程式前，針對現行 `v1.5.77` 實際程式碼盤點關鍵耦合點：

| 檢驗項目 | 實測現況 | 潛在風險 | 本計畫防禦策略 |
| :--- | :--- | :--- | :--- |
| **`KeyboardMode` 枚舉耦合** | `KeyboardMode.` 在 [KeyboardWanderImeService.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt) 出現 **73 處**、[KeyboardCanvasView.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardCanvasView.kt) **12 處**、[LayoutSpec.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/LayoutSpec.kt) **11 處**、[QuickInputLayoutTest.kt](../../android-app/ime/src/test/java/com/keyboardwander/ime/QuickInputLayoutTest.kt) **26 處** | 若每增一語就加一個 `KeyboardMode`（如 `JA`、`KO`、`VI`、`TH`、`MY`、`KM`…），會造成數十處 `when`/`if` 散彈式修改，極易誤傷注音滑打、大千 41 邊界重力、密碼盤或符號返回 | **僅新增單一 `KeyboardMode.ASIAN_LANG`**，內部再委派給獨立模組 `:multilingual` 的 `AsianLanguageId`；未來擴充至 10+ 亞洲語系時，`:ime` 主服務零新增分支 |
| **C++ 核心引擎（`core-engine/`）** | 現行 `FK_ABI_VERSION = 7`、`CompositeLanguageModel` 剛達成 `p99 = 165 µs` 且 `Dict mmap Dirty = 0 KB` | 改動 C++ 引擎或 JNI 符號恐波及注音／拼音延遲、16 KB ELF 對齊或觸發 NDK 雙 ABI 回歸 | **Stage 1 與 Stage 2 均「零改動 C++ 與 JNI」**：純演算法與唯讀 `MappedByteBuffer` 詞庫全數置於純 Kotlin `:multilingual` 模組 |
| **3 行程物理零聯網隔離（Gate 4）** | `:ime` 物理隔離於 `:app-settings` 與 `:offline_ai`；Gate 4C1 掃描 `:ime` / `:core-ffi` / `:ipc-contract` / `:pixel-board` 共 427 個類別 | 新增模組若未納入 Gate 4C1 掃描，可能形成隔離破口 | 比照 `:pixel-board` 建立獨立純淨模組 **`:multilingual`**，直接加入 [app/build.gradle.kts](../../android-app/app/build.gradle.kts) **Gate 4C1 字節碼白名單掃描** |
| **Direct Boot (`BFU`) / 密碼框 / 裝甲態** | 密碼框強制 `QWERTY_PASSWORD`；BFU 解鎖前不可碰 CE `filesDir` | 外語組字緩衝或外部 `.langpack` 若誤在 BFU 或密碼框啟用，會引發崩潰或個資洩漏 | 密碼框強制鎖定 `QWERTY_PASSWORD`（繞過 `ASIAN_LANG`）；Stage 1 純演算法 100% 支援 BFU；Stage 2 CE `.langpack` 強制 `isUserUnlockedSafe()` 守門，未解鎖自動退回純假名模式 |
| **現有中／英使用者零干擾** | 現行 `[中/En]`（`KeyAction.MODE_TOGGLE_ZH_EN`）在 `LayoutSpec.kt` 6 處與 `KeyboardWanderImeService.kt:5194` 負責中英秒切 | 若強制把外語塞進預設循環，會拖慢 95% 純中英使用者的打字節奏 | **預設外語清單為空（`enabledAsianLangsCsv = ""`）**：未勾選外語時，`[中/En]` 行為與 `v1.5.77` **位元級完全一致**、`:multilingual` 零實例化（`0 B` RAM、`0 µs` 延遲） |
| **商業開源授權紅線（`AGENTS.md` §4）** | Ad-supported / Tip-Jar 屬商業使用，嚴禁 `GPL` / `LGPL` 靜態連結 / `CC BY-ND` / `NC` | 常見開源韓文 `libhangul`（LGPL）、日文 `Anthy`（GPL）皆違規 | **韓文 2-Set、越南 Telex、泰文 Kedmanee、日文羅馬字全自研純演算法（MIT）**；Stage 2 日文轉漢字僅採 **Google `Mozc` 詞典（`BSD-3-Clause`）**，100% 商業合規 |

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
        Reg["AsianLangPackRegistry<br/>CE 路徑檢查 + BFU 守門"]
    end

    subgraph Multilingual[":multilingual (新建純 Kotlin 零聯網模組・納 Gate 4C1)"]
        Profile["AsianLanguageId & Profile"]
        Layouts["AsianLayoutBuilder<br/>宣言式鍵位表 (純資料)"]
        Coord["AsianInputCoordinator<br/>統一組字／退格／候選介面"]
        KO["Korean2SetComposer"]
        VI["VietnameseTelexComposer"]
        TH["ThaiKedmaneeDirect"]
        JA["JapaneseRomajiComposer"]
        JaDict["JaKanjiMmapReader<br/>Stage 2: FKDICT01 kind=7<br/>ReadOnly MappedByteBuffer"]
        Coord --> KO
        Coord --> VI
        Coord --> TH
        Coord --> JA
        JA -. "可選掛載" .-> JaDict
    end

    subgraph ImeService[":ime (物理零聯網鍵盤進程)"]
        IME["KeyboardWanderImeService<br/>僅 1 個 KeyboardMode.ASIAN_LANG<br/>6 處精準接點"]
        Canvas["KeyboardCanvasView<br/>完全沿用既有繪製與觸控引擎"]
        CandBar["CandidateBarView<br/>完全沿用既有 220ms 確認動效"]
    end

    LangUI --> Prefs
    PackDL -- "原子寫入 CE filesDir/langpacks/" --> Reg
    IME --> Prefs
    IME --> Coord
    IME --> Layouts
    Layouts --> Canvas
    Coord --> CandBar
    JaDict --> Reg
```

### 關鍵設計亮點
1. **極小化 `:ime` 接點（僅 6 處）**：
   - `KeyboardWanderImeService.kt` 僅在以下 6 個明確邊界串接 `AsianInputCoordinator`（當且僅當 `mode == KeyboardMode.ASIAN_LANG` 時進入，否則原路徑 **100% 不動**）：
     1. `commitActiveComposingIfAny()`：切模式／關鍵盤／開語音／開面板時先送出外語組字緩衝並清空。
     2. `onKeyPress` 之 `CHAR` / `SHIFT` / `BACKSPACE` / `SPACE` / `ENTER`：委派給 `AsianInputCoordinator.onAction(...)` 回傳純資料 `ComposerResult(commitText, composingText, candidates, consumeShift)`。
     3. `KeyAction.MODE_TOGGLE_ZH_EN`：
        - 未啟用任何外語：維持原本 `中文 ↔ 英文` 兩段秒切。
        - 已啟用外語：短按依使用者勾選清單循環（如 `中文 → 英文 → 日文 → 韓文 → 中文`），**長按 `[中/En]` 彈出直覺語言膠囊選單一鍵直達**（免連按多次）。
     4. `MODE_SYMBOLS` / `MODE_RETURN_ALPHA`：切去符號盤再返回時透過既有 `lastAlphaMode` 精準回到原本的 `ASIAN_LANG` 與對應語種。
     5. `onCandidateSelected(index)`：若處於 `ASIAN_LANG`，委派給 `AsianInputCoordinator.selectCandidate(index)` 上字（完全複用既有 `CandidateBarView` 220 ms 動效與震動／音效回饋）。
     6. `syncKeyboardLayout()`：`KeyboardMode.ASIAN_LANG` 交由 `AsianLayoutBuilder.buildRows(activeAsianLang, shiftState, ...)` 產生標準 `List<List<KeySpec>>`，直接餵給 `KeyboardCanvasView`（自動繼承 26 套主題、單手／浮動模式、4 邊拖拉、圓角、間距、觸覺回饋）。
2. **`KeyboardCanvasView.kt` 零破壞**：
   - `KeyboardMode.ASIAN_LANG` 不觸發注音大千 41 邊界重力、不觸發英文滑打、不觸發中英角標快滑衝突；數字列開關與按鍵高度自動沿用既有標準鍵盤比例。
3. **跨 App 語言記憶（`perAppLanguageMemory`）安全相容**：
   - 現有 `AppLangState` 僅記錄 `englishMode: Boolean` 與 `simplifiedMode: Boolean`；可選補一個可空欄位 `asianLangId: String? = null`（純 RAM-only，不落盤、零個資），切回 LINE 聊天室自動記住你剛剛在該 App 用韓文或日文。

---

## 三、分階段實施藍圖（嚴格隔離、逐步驗證）

### 階段 0：架構防護與獨立開發分支（上線保護鎖）
- **分支策略**：
  - `main` 維持封測穩定線（`v1.5.77+`），只接緊急修補與正式上架調整。
  - 所有多語開發一律於獨立分支 **`feat/asian-multilingual-stage1`** 進行，絕不污染即將上線的主線。
- **零回歸基準線**：
  - 任何合併回 `main` 前，必須 100% 通過既有的 **263+ JVM 單測**、`verify_repo_hygiene.py`、`admin-console` 單測、**Gate 4A / 4B / 4C1（含 `:multilingual`）/ 4C2 / 4C3**，以及實機繁中／英文／密碼框／Direct Boot 煙霧測試。

---

### 階段 1：多語底座 ＋ 零詞庫亞洲 4 語核心（`KO` / `VI` / `TH` / `JA-Romaji`）

**目標**：**APK 體積幾乎 +0 MB（< 60 KB bytecode）**、零外部下載即可立刻在鍵盤上直接打出韓文、越南文、泰文、日文平／片假名，並替後續印尼／馬來／菲律賓／緬／高棉／寮文鋪平道路。

#### 1.1 `:multilingual` 核心介面與資料契約
- `AsianLanguageId`（穩定字串 ID，與未來 `.langpack` 通用）：
  - `"ja_romaji"`：日文（羅馬字 → 平／片假名；Stage 2 自動升級漢字）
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
      val consumeBackspace: Boolean = false,
      val handled: Boolean = true,
  )
  ```

#### 1.2 四大語言核心規格（純演算法・商業 MIT 自研）
1. **韓文 2-Set 兩套式（`Korean2SetComposer`）**
   - 鍵位：標準韓國 KS X 5002 2-Set（3 排字母鍵＋Shift 支援雙子音 `ㅃ ㅉ ㄸ ㄲ ㅆ` 與複合母音 `ㅒ ㅖ`）。
   - 即時組合演算法：Unicode Hangul Syllables 公式 `0xAC00 + (L * 21 + V) * 28 + T`，完整支援 11 組複合母音（如 `ㅗ+ㅏ→ㅘ`、`ㅜ+ㅓ→ㅝ`、`ㅡ+ㅣ→ㅢ`）與 11 組雙終聲（如 `ㄱ+ㅅ→ㄳ`、`ㄹ+ㄱ→ㄺ`、`ㅂ+ㅅ→ㅄ`）。
   - **自動連音拆解（必備手感）**：輸入終聲後若緊接母音（例如 `ㅎ+ㅏ+ㄴ` 再按 `ㅏ`），自動送出 `하` 並把 `ㄴ` 移作下字初聲組成 `나`（`하나`）；若雙終聲後接母音（如 `닭 + ㅣ`），自動拆成 `달` + `기`（`달기`）。
   - **智慧退格拆字**：組字中按退格不是刪掉整字，而是依「雙終聲 → 終聲 → 複合母音 → 母音 → 初聲」逐層還原。
2. **越南文 Telex（`VietnameseTelexComposer`）**
   - 鍵位：直接沿用標準英文 QWERTY（支援 Shift 大小寫，零學習門檻）。
   - 詞緩衝規則（每字單詞即時重算，空白／標點送出）：
     - 字母修飾：`aa→â`、`aw→ă`、`ee→ê`、`oo→ô`、`ow→ơ`、`uw→ư`、`w→ư`（孤立或字首後）、`dd→đ`。
     - 5 聲調鍵：`s`（銳音 `´`）、`f`（玄音 `` ` ``）、`r`（問音 `̉`）、`x`（跌音 `̃`）、`j`（重音 `̣`）、`z`（清除聲調）。
     - **標準越南語聲調落點規則**：優先標於帶帽母音（`ê/ơ/â/ă/ô/ư`），再依雙母音／三母音規則（如 `oa/oe/uy` 與尾輔音有無決定主母音位置，例 `hoà/hòa`、`tiếng`、`người`）。
     - **雙鍵還原防誤觸（打英文單字救星）**：連按兩次觸發鍵自動還原原始字母（如打英文 `pass`：`pa → pá → pass`；`book`：`bo → bô → book`；`feed`：`fe → fê → feed`）。
3. **泰文 Kedmanee（`ThaiKedmaneeLayout`）**
   - 鍵位：標準泰國 TIS 820-2538 Kedmanee **4 排鍵位**（第 1 排含泰文子音／數字，第 2–4 排完整覆蓋 44 子音、母音與 4 聲調符號 `่ ้ ๊ ๋`＋Shift 層完整次字元）。
   - 無需選字詞庫、直接按鍵即出字；因泰文 4 排按鍵較密（11–12 鍵/排），於 `LayoutSpec` / `AsianLayoutBuilder` 自動沿用類似大千 41 鍵的緊湊字型縮放比例確保不裁切。
4. **日文羅馬字轉假名（`JapaneseRomajiComposer`）**
   - 鍵位：標準英文 QWERTY（支援 `-`→`ー` 長音符、`[`/`]`→`「`/`」`、`,`→`、`、`.`→`。`）。
   - 完整羅馬字轉換表（Hepburn + 訓令式相容：`si/shi→し`、`ti/chi→ち`、`tu/tsu→つ`、`hu/fu→ふ`、`zi/ji→じ`、拗音 `kya/sha/cha/nya/hya/mya/rya/gya/ja/bya/pya`、外來語小假名 `fa/fi/fe/fo/ti/di/va/vi/vu/ve/vo/xa/la/xtu/ltu`）。
   - 促音（`kk→っk`、`tt→っt`、`ss→っs` 等雙輔音自動插 `っ`）與撥音（`nn→ん`、`n'`→`ん`、`n` 後接非母音非 `y` 自動轉 `ん`，如 `nihon` + 空白 → `にほん`）。
   - **候選列即時切換**：輸入假名時，候選列第 1–3 位即時提供 `[平假名, 片假名, 原羅馬字]`（例如打 `ramen` → `らめん / ラーメン / ramen`；打 `arigatou` → `ありがとう / アリガトウ / arigatou`），點選即可上字，Stage 2 掛載詞庫後漢字自動排進候選列！

#### 1.3 設定頁與使用者設定（`Prefs schema 32 → 33`）
- [KeyboardWanderPrefs.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt) 新增 2 個純字串欄位（預設空字串，舊版自動遷移零破壞）：
  - `enabledAsianLangsCsv: String = ""`（白名單驗證，如 `"ja_romaji,ko_2set,vi_telex,th_kedmanee"`）
  - `activeAsianLang: String = ""`（上次使用的外語 ID）
- 設定頁「進階 → 多國語言鍵盤（亞洲語系）」提供純勾選清單（含試用說明與各語種鍵位簡介），勾選即時透過 `updateAtomic` 生效；取消全部勾選即刻回到純中／英模式。

#### 1.4 階段 1 測試矩陣
- `:multilingual` 新增至少 **60+ 條純 JVM 單元測試**：
  - 韓文：初／中／終聲合成、複合母音、雙終聲連音拆解、逐層退格、Shift 雙子音。
  - 越南文：全部母音修飾＋5 聲調＋`z` 去調、大小寫保留、標準聲調落點、雙鍵還原英文單字（`book`, `pass`, `good`, `free`, `address`）。
  - 泰文：Kedmanee Unshifted / Shifted 全鍵位映射完整性與無空鍵驗證。
  - 日文：清音／濁音／半濁音／拗音／促音／撥音／長音／平片假名切換與退格。
  - 整合防呆：空外語清單下 `[中/En]` 行為 100% 不變、密碼框強制 `QWERTY_PASSWORD`、BFU 下不碰 CE 儲存。

---

### 階段 2：日文假名轉漢字離線詞庫（BSD-3-Clause `Mozc` → 雙簽 `.langpack`）

**目標**：在不增大主 App 體積、不更動 C++ ABI、100% 遵守商業開源授權前提下，讓日文具備實用的**「平假名 → 漢字／片假名／常用詞」離線整詞選字**。

#### 2.1 商業合規詞源與建置管線（離線編譯）
- **詞源**：Google **`Mozc`** 系統詞典（`data/dictionary_oss/dictionary00.txt`～`dictionary09.txt`，**`BSD-3-Clause`**，明確列入 [AGENTS.md](../../AGENTS.md) §4 商業白名單）。
- **建置腳本**：新增離線 Python 工具 `lexicon-pipeline/build_ja_langpack.py`：
  - 篩選常用高頻詞條（依 Mozc cost 排序，精簡版前 80,000–120,000 詞條即可覆蓋 98%+ 日常單字與複合詞，體積僅約 **3–5 MB**，遠小於動輒 30 MB 的肥大字典）。
  - 產出純數據零拷貝二進位檔 **`ja_mozc_v1.fkdict`**（沿用既有 `FKDICT01` 64-byte header，指定 **`kind = 7` `JaKanjiDict`**）：
    - `table0`：依平假名 UTF-8 字典序排序的索引表 `(reading_off, reading_len, entry_start, entry_count)`，供 `O(log N)` 二分搜尋。
    - `table1`：各讀音下依 Mozc cost 升序排列的候選詞陣列 `(surface_off, surface_len, cost_u16)`。
    - `strpool`：緊湊 UTF-8 字串池。
  - 產出物透過既有離線 **`fk_signer`** 簽發 **`Ed25519 + NIST ML-DSA-65`** 雙簽章並附 **`SHA-512 + BLAKE3-512`** 雙雜湊，託管至既有 Cloudflare R2 `keyboardwander-packs`。
  - 同步更新 `THIRD_PARTY_LICENSES.md` 與 3 份 `THIRD-PARTY-NOTICES.txt`（載明 Google `Mozc` BSD-3-Clause 授權聲明）。

#### 2.2 下載、驗簽與掛載流程（100% 複用既有抗量子管線）
1. **下載（僅限 `:app-settings`）**：
   - 於設定頁「多國語言鍵盤」日文項目旁顯示 **「下載日文漢字詞庫 (~4 MB · BSD-3-Clause)」**。
   - 沿用 [ManifestUpdater.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/ManifestUpdater.kt) 既有 `verifySignedEnvelope()`（雙簽）＋ `SHA-512` ＋ `BLAKE3-512` 雙雜湊驗證，通過後原子寫入 CE `filesDir/langpacks/ja_kanji.fkdict`（失敗即清暫存，絕不留殘檔）。
2. **唯讀掛載（`:multilingual` in `:ime`）**：
   - `JaKanjiMmapReader` 僅於 `isUserUnlockedSafe() == true` 且開啟日文模式時以 `FileChannel.map(FileChannel.MapMode.READ_ONLY)` 掛載（背景 `ioExecutor` 載入，UI 執行緒零磁碟 I/O）。
   - 查詢流程：使用者輸入 `nihongo` → `JapaneseRomajiComposer` 產出平假名 `にほんご` → `JaKanjiMmapReader.lookup("にほんご", limit = 12)` + 前綴補全 → 候選列即時呈現 **`日本語 / にほんご / ニホンゴ`**，且支援長詞前綴漸進補全（打 `ariga` 即提示 `ありがとう / 有難う`）。
   - 記憶體水位：走 OS 唯讀 page cache，`:ime` Dirty RAM 增量 **< 256 KB**。
   - **Fail-Open 優雅降級**：未下載詞庫、BFU 鎖屏解鎖前、或檔案校驗異常時，日文模式自動退回純假名／片假名候選，**絕不崩潰或卡頓**。

---

### 階段 3：未來亞洲語系無痛擴張路線（底座完成後的純資料增量）

階段 1 底座完成後，後續擴充其他主流亞洲語系皆不需要再改 `:ime` 核心：
1. **立即零詞庫擴充**：**印尼文／馬來文／菲律賓文**（拉丁 QWERTY，只需加 1 筆 `AsianLanguageId` 與標籤）、**緬甸文 / 高棉文 / 寮文**（各補 1 份宣言式鍵位表 JSON/Kotlin，零演算法）。
2. **進階輸入方式**：**日文 12 鍵 Flick**（類手機 50 音 12 宮格，複用既有方向滑動判定與 `JaKanjiMmapReader`）、**粵語粵拼（Jyutping）**（MIT/Unicode 詞表編譯為 `FKDICT01 kind=7` 同格式複用）。
3. **南亞／西亞（若有需求）**：印地文（InScript）與阿拉伯文（須獨立安排 RTL 游標與雙向排版專項測試）。

---

## 四、檔案異動預估清冊（供審查影響範圍）

### 階段 1 預估異動
- **新增模組（零影響既有程式）**：
  - `android-app/multilingual/build.gradle.kts`
  - `android-app/multilingual/src/main/java/com/keyboardwander/multilingual/`
    - `AsianLanguageId.kt`
    - `AsianComposer.kt`
    - `Korean2SetComposer.kt`
    - `VietnameseTelexComposer.kt`
    - `ThaiKedmaneeLayout.kt`
    - `JapaneseRomajiComposer.kt`
    - `AsianInputCoordinator.kt`
  - `android-app/multilingual/src/test/java/com/keyboardwander/multilingual/`（60+ 純 JVM 測試）
- **最小化既有檔案接點**：
  - `android-app/settings.gradle.kts`、`android-app/ime/build.gradle.kts`、`android-app/app/build.gradle.kts`（納入 `:multilingual` 並加入 **Gate 4C1 掃描**）
  - `android-app/ipc-contract/.../KeyboardWanderPrefs.kt`（schema `32 → 33`，新增 `enabledAsianLangsCsv` / `activeAsianLang`，預設空字串）
  - `android-app/ime/.../LayoutSpec.kt`（新增 1 個 `KeyboardMode.ASIAN_LANG` + 委派呼叫）
  - `android-app/ime/.../KeyboardWanderImeService.kt`（6 處精準接點，僅於 `mode == KeyboardMode.ASIAN_LANG` 生效）
  - `android-app/app-settings/.../AsianLanguagesSection.kt`（新增設定卡片，掛入進階設定）
- **絕對不碰的檔案（階段 1）**：
  - `core-engine/**`（C++ 核心 0 改動）
  - `android-app/offline_ai/**`（語音／手寫／翻譯 0 改動）
  - `android-app/pixel-board/**`（像素白板 0 改動）
  - `android-app/ime/.../KeyboardCanvasView.kt`（繪製與觸控核心盡量 0 改動，或僅 1 行數字列判斷）

---

## 五、開工前請確認的 3 個產品決策

為確保做出來完全符合你的操作直覺，開工前請幫我拍板這 3 點（目前皆已列出推薦預設）：

1. **多語切換操作方式**：
   - **（推薦）預設空清單（零干擾）＋ 勾選外語後：`[中/En]` 短按輪換啟用語言、長按彈出語言清單直選**（中英用戶零學習成本，多語用戶單手秒切）。
   - 或者：工具列另外加一顆獨立的地球切換鍵。
2. **日文首波鍵盤形式**：
   - **（推薦）先做「羅馬字 QWERTY」**（上手快、免畫全新 12 宮格），**日文 12 鍵 Flick** 放進階段 3。
   - 或者：階段 1 同時做羅馬字＋12 鍵 Flick（工期較長）。
3. **開工時機**：
   - **（推薦）等 `v1.5.77` 正式上線穩定後，立刻於獨立分支 `feat/asian-multilingual-stage1` 動工**（完全不干擾這波上架審查）。
   - 或者：現在就開獨立分支先把階段 1 寫完並跑完測試，等上架穩了再合併。
