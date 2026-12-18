# Keyboard-Wander V1.1 注音核心體驗升級規劃：按反容錯、長句分段改詞與首碼上下文習慣關聯

* **Author:** luke
* **Status:** Planned (Target: V1.1 Post-Closed-Testing Iteration)
* **Date:** 2026-12-18

--------------------------------------------------------------------------------

## Overview

本規劃文件定義三項面向台灣高頻注音打字族群的核心輸入引擎升級，預定作為 V1.0 封閉測試完成後之 **V1.1 重點迭代項目**（亦可視封測回饋提前納入 Stage 1 後續小版更新）：

1. **大千 41 鍵「聲韻母按反」自動重排容錯（Zhuyin Out-of-Order Transposition Tolerance）**：修正手機高速雙拇指搶拍輸入時，因先按韻母或介音、後按聲母（例如將「這 `ㄓㄜˋ`」敲成 `ㄜㄓˋ`、將「好 `ㄏㄠˇ`」敲成 `ㄠㄏˇ`、將「小 `ㄒㄧㄠˇ`」敲成 `ㄧㄒㄠˇ`、或將「光 `ㄍㄨㄤ`」敲成 `ㄍㄤㄨ`）被 `Track A` 提前切斷成兩字的問題，在不破壞既有正常連打與簡拼準確率的前提下，自動重組並納入候選。
2. **長句分段改詞（Interactive Segment Editing / Partial Candidate Replacement）**：打破現行「點選任何候選詞即整句提交並清空緩衝區」的限制，複用 McBopomofo `Formosa::Gramambular2::ReadingGrid` 原生遊標與覆寫能力，讓使用者能在長句組字送出前，直接於任意段落重選同音詞、移動組字游標或點擊分段跳轉，最後再整句確認上屏。
3. **首碼注音「前 1～2 字上下文習慣性關聯」（Context-Aware First-Symbol Association）**：當使用者已送出前 1～2 個中文字（例如輸入框游標前為「台北」或「非常」），接下來**只要打出第一個注音符號**（尚未補齊韻母與聲調，例如 `ㄏ` 或 `ㄐ` 或 `ㄎ`），引擎即刻結合 `AssociatedPhrasesV2`（零拷貝 `mmap`）與個人 `SQLCipher` 習慣紀錄，優先浮出吻合前文且首字讀音相符的習慣接續字詞（例如 `台北` + `ㄏ` → `火`／`火車站`；`台北` + `ㄕ` → `市`／`市政府`／`市長`；或個人常打的 `台北` + `ㄐ` → `捷運`）。

三項改動皆嚴格遵守專案憲法：所有核心邏輯保留於純 C++ `core-engine`（確保未來 Stage 2 iOS `.xcframework` 直接共用與 `<= 40MB` 記憶體限制），`:ime` 維持物理 0 聯網、0 額外權限、詞庫唯讀 `mmap` 零髒頁，且單鍵解碼延遲必須維持在 `p99 < 300 µs` 之內。

--------------------------------------------------------------------------------

## Part 1：大千 41 鍵「聲韻母按反」自動重排容錯

### 1.1 現行行為與問題根因

在現行 [keyboard_wander_engine.cpp](../../core-engine/src/keyboard_wander_engine.cpp) 的 `applySingleCharToState()`（`Track A`）中：

* 當標準大千 41 鍵（`zhuyin_layout_ == FK_ZHUYIN_STANDARD`）已有尚未定音的 `reading_buf_` 時，若新進按鍵 `incoming` 觸發 `overlaps || reverses`：
  * `reverses` 定義為：`(incoming.hasConsonant() && (cur.hasMiddleVowel() || cur.hasVowel())) || (incoming.hasMiddleVowel() && cur.hasVowel())`。
* 只要 `cur` 本身已能單獨構成一個合法的一聲單字讀音（`hasRealMandarinUnigram(lm_, cur, cur_reading)`），引擎會**立刻把 `cur` 當作一聲送進 `grid_`**，再把 `incoming` 視為下一個新音節的開頭。
* **造成按反必錯的原因**：多數介音（`ㄧ/ㄨ/ㄩ`）與單韻母（`ㄚ/ㄛ/ㄜ/ㄞ/ㄟ/ㄠ/ㄡ/ㄢ/ㄣ/ㄤ/ㄥ/ㄦ`）本身都是合法的一聲漢字讀音。因此：
  * 想打「這 `ㄓㄜˋ`」卻按成 `ㄜ` + `ㄓ` + `ˋ` → `ㄜ` 先被 auto-commit 為一聲，`grid_` 變成 `["ㄜ", "ㄓˋ"]`（出現「餓智／惡制」），候選列完全不會出現「這」。
  * 想打「好 `ㄏㄠˇ`」卻按成 `ㄠ` + `ㄏ` + `ˇ` → `ㄠ` 被 auto-commit 為一聲，變成 `["ㄠ", "ㄏˇ"]`（兩字）。
  * 想打「光 `ㄍㄨㄤ`」卻按成 `ㄍ` + `ㄤ` + `ㄨ` → `ㄍㄤ` 被 auto-commit 為「剛」，後面剩孤立的 `ㄨ`（「屋」）。

### 1.2 核心設計：有界視窗重排軌道（`Track R`）

為避免直接修改 `Track A` 破壞原本設計給連打（例如不按空白一聲直打 `ㄓㄉㄠˋ` =「知道」、`ㄧㄏㄠˋ` =「一號」）與純聲母簡拼（例如 `ㄋㄕㄅㄕ` =「你是不是」）的確定性語意，本方案採取**旁路無破壞的 `Track R`（Transposition Reorder Track）**：

1. **觸發前置條件（Guard Rails）**
   * 僅作用於大千 41 鍵模式，且未關閉容錯旗標 `FK_FLAG_NO_ORDER_TOLERANCE`（對應設定 `KeyboardWanderPrefs.zhuyinOrderTolerance`，預設 `true`）。
   * 不干擾純聲母簡拼（聲母 + 聲母屬於 `overlaps`，絕不觸發重排）與雙音節正常連打之基礎路徑。
2. **有界音節合併判定（Bounded 1-Syllable Transposition）**
   * 觀察緩衝區尾端「剛被 `reverses` 切開的相鄰兩段」或「目前未送出音節 + 上一個剛被 auto-commit 的無聲調一聲短音節」：
     * 設前段為無聲調部件集合 $S_1$（來自 `key_history_` 尾端第 $k-1$ 音節，最多 2 個非聲調符號），後段為當前音節 $S_2$（含聲母／介音／韻母與可選的尾端聲調鍵 $T$）。
     * **無衝突合法性檢查**：
       1. $S_1 \cup S_2$ 在 `Formosa::Mandarin::BopomofoSyllable` 的三個槽位（`ConsonantMask`、`MiddleVowelMask`、`VowelMask`）皆**各自最多只有 1 個成分**（完全不重疊 `isOverlappingWith == false`），且至少包含聲母與韻母／介音的亂序交換（即原本發生了 `reverses`）。
       2. 組合後的新音節 $S_{\text{merged}}$ 加上聲調 $T$（若有打聲調則固定為 $T$；若尚未打聲調則試 5 個聲調），必須存在於 `McBopomofoLM` 詞庫且有實質漢字 Unigram（`hasRealMandarinUnigram`）。
3. **雙軌並存與分數仲裁（不誤殺正常一聲連打）**
   * **情境 A（尾音節明確打出聲調，如 `ㄜㄓˋ` → `ㄓㄜˋ`、`ㄠㄏˇ` → `ㄏㄠˇ`）**：
     * 幾乎不會有人故意先打「哦/阿(一聲)」再緊接「ㄓˋ」；且「這」的單字 unigram 權重顯著高於兩字強拆組合（對兩字拆分結果加上合理的雙字斷裂懲罰 `kSplitPenalty`）。
     * 結果：**「這」躍居候選第 1 名，原兩字拆解（如「餓制」）保留於第 2～3 名之後供兜底**。
   * **情境 B（介音＋韻母音節內按反，如 `ㄍㄤㄨ` → `ㄍㄨㄤ`、`ㄐㄧㄢ` 按成 `ㄐㄢㄧ`）**：
     * `Track A` 的第二段剩孤立介音 `ㄨ` 且通常組不出高頻雙字詞，而重排後 `ㄍㄨㄤ`（「光／廣／逛」）或接續 `ˋ`（「逛」）為單一高頻音節。
     * 結果：**重排音節直接進入 `Track A` 候選或以高分排序置頂**。
   * **情境 C（整串尚未打聲調，且「一字重排」vs「兩字詞」皆合理，如 `ㄧㄏㄠ` =「一毫」vs「好」；`ㄧㄒㄠ` =「一小」vs「小」）**：
     * 若兩字在 `McBopomofoLM` 本身組成高頻雙字詞（例如 `ㄧ ㄏ ㄠ ˇ` 的「一好」並非常用詞、而 `ㄧ ㄉ ㄧ ㄥ ˋ` 的「一定」是高頻詞）：
       * 只要 `Track A` 的兩字在詞庫裡**有合法多字詞組（`spanningLength >= 2`，如「一定」、「一號」）**，多字詞永遠優先於重排單字！
       * 若 `Track A` 兩字沒有多字詞組（只是兩顆硬湊的單字），則依詞頻權重將高頻重排單字排入 Top 1～2，同時把原拆解保留於候選列。
   * **情境 D（長句途中按反，如 `ㄨㄛˇ` + `ㄜㄓˋ` =「我這」）**：
     * 若合併最後一字與前一字能讓 `grid_` 尾端接出更高分的整句路徑（例如「我這」為常用雙字詞或大幅提升總分數），允許將最後這一段以重排後的音節替換並重跑 `grid_->walk()`，同時提供未重排的備選候選。
4. **浮動注音條（`reading_text`）體驗一致**
   * 當 Top-1 採用了 `Track R` 的重排結果時，左上角浮動注音膠囊同步顯示糾正後的讀音（例如 `ㄓㄜˋ`）或附上輕量識別提示（例如 `ㄓㄜˋ · 容錯`），讓使用者在視覺上能明確理解候選字為何出現，且按 `⌫`（Backspace）仍嚴格依 `key_history_` 逐鍵還原，行為可預期。

--------------------------------------------------------------------------------

## Part 2：長句分段改詞（Interactive Segment Editing）

### 2.1 現行行為與限制

檢視現行 [keyboard_wander_engine.cpp:1391-1402](../../core-engine/src/keyboard_wander_engine.cpp#L1391-L1402) 與 [reading_grid.h](../../third_party/McBopomofo/Source/Engine/gramambular2/reading_grid.h)：

* 目前 `KeyboardWanderEngine` 在 `FK_KEY_SELECT_CANDIDATE` 收到任何索引時，一律直接將 `current_candidates_[idx].text` 寫入 `committed` 並呼叫 `clearComposingState()`。
* `rebuildCandidates()` 目前只向 `grid_` 查詢最後一個位置 `grid_->candidatesAt(grid_->length())` 並將前綴與尾詞手動拼接成全句候選，並未暴露 `grid_->cursor()` 與 `grid_->overrideCandidate()`。
* 使用者打完 5～8 字長句（如「今天天氣真好我想去散步」）若發現前面「天氣」或中間「真」選錯字，只能整句送出後回頭刪字，或全部 `⌫` 重打。

### 2.2 核心架構：複用 `ReadingGrid` 游標與節點鎖定機制

McBopomofo 內建的 `Formosa::Gramambular2::ReadingGrid` 已完整實作本機版分段改詞所需的資料結構與演算法，無須重造輪子：

* `grid_->cursor()` / `grid_->setCursor(size_t)`：取得與移動以「音節索引（0..`length()`）」為單位的組字游標。
* `grid_->candidatesAt(size_t loc)`：回傳覆蓋游標位置 `loc` 的所有候選詞 `ReadingGrid::Candidate`（含多音節長詞與單音節字，`reading` 中以 `-` 分隔音節，可精確推算 `span_len`）。
* `grid_->overrideCandidate(size_t loc, const Candidate& cand, Node::OverrideType::kOverrideValueWithHighScore)`：鎖定該區間的指定用詞，隨後呼叫 `grid_->walk()` 即可自動重算整句最佳分詞與前後段銜接！

#### 核心狀態與互動規則設計

1. **區分「全句上屏」vs「局部段落覆寫」**
   * 為每個候選項目 `CandItem` 增設中繼屬性：
     * `span_start`（起始音節索引，`0`-based）
     * `span_end`（結束音節索引，`exclusive`）
     * `is_full_sentence`（是否代表整句結果：`span_start == 0 && span_end == grid_->length()`，或為整句簡拼／中英混打全句）
   * **點擊行為決策表**：
     * **情況 1（組字僅 1 個詞、或點擊「全句候選」／簡拼／混打英文）**：維持現行體驗，**點一下直接整串上屏並清空緩衝區**（確保快打單詞、雙字詞的點擊次數與現在完全一致，零多餘步驟）。
     * **情況 2（組字含 $\ge 2$ 個段落，且使用者點擊了某個「局部詞」或「單字」）**：
       1. 呼叫 `grid_->overrideCandidate(edit_cursor, matched_cand, OverrideType::kOverrideValueWithHighScore)` 鎖定該詞。
       2. 重新執行 `grid_->walk()` 得到更新後的整句 `composing_text`。
       3. **不立刻上屏也不清空 `grid_`**，而是將編輯游標自動推進至該詞結束位置 `span_end`（若已到達句尾，則保持組成態讓使用者確認，或顯示「✓ 全句上屏」第一格快捷確認卡；或若全句所有段落皆已確認且位於句尾時依設定決定是否自動推進/待命）。
       4. 重新列出新游標處的候選詞（第 1 格為「✓ 確認整句：`{更新後整句}`」或於工具列／候選列首顯示明確整句確認項，後方緊接下一段的候選字詞）。
2. **長句內移動游標與多點修改**
   * 新增核心事件 `FK_KEY_MOVE_CURSOR`：
     * `keycode == 0`：左移一個音節或上一段落（`cursor - 1`）
     * `keycode == 1`：右移一個音節或下一段落（`cursor + 1`）
     * `keycode >= 0x100`：直接跳轉至指定音節索引 `keycode - 0x100`（供點擊浮動注音條段落時使用）
   * 移動游標時，若有未定調的 `reading_buf_` 先暫存或僅在 `reading_buf_.isEmpty()` 時允許移動（若正打一半注音，先完成或自動斷開當前音節再移動）。
   * 鎖定段落後若發現改錯，隨時可用 `[◄]` / `[►]` 移回該段落重選，或按 `⌫` 刪除游標前的一個音節／字元。
3. **整句上屏與 SQLCipher 詞頻學習**
   * 當使用者按 `Enter`、在游標位於尾端且無待選聲調時按 `Space`、或點擊候選列「整句確認」項目時：
     * 將最終定稿的整句一次 `commitText` 給 App。
     * 將整句中各個使用者手動 `overrideCandidate` 選過的 `(reading, phrase)` 片段逐一寫入 `UserDb`（AES-256 SQLCipher 學習庫；在密碼／裝甲模式下維持凍結），讓下次打同句時直接選對，無需再分段改詞。

### 2.3 跨層契約與 UI 互動設計

#### A. C ABI 與 JNI 層（`core-engine` & `:core-ffi`）
* 將 `FK_ABI_VERSION` 由 `1` 升級為 `2`（同步更新 `NativeCoreEngine.kt` 與 `keyboard_wander_jni.cpp` 斷言檢查）。
* 新增 / 擴充介面：
  * `fk_key_event_type_t` 新增 `FK_KEY_MOVE_CURSOR = 7`（`FK_KEY_COMMIT_SENTENCE = 8`）。
  * `fk_candidate_t` 增補 `uint16_t span_start`、`uint16_t span_end`、`uint8_t is_full_sentence`。
  * `fk_response_t` 增補：
    * `uint16_t syllable_count`（`grid_->length()`）
    * `uint16_t active_syllable_cursor`（目前編輯音節位置）
    * `uint16_t active_segment_utf16_start` / `active_segment_utf16_end`（目前正編輯段落在 `composing_text` 的 UTF-16 範圍，供 Android 以底線／選區色凸顯）
    * `const char* segmented_reading_text`（以 `|` 分隔音節的讀音字串，如 `ㄐㄧㄣ|ㄊㄧㄢ|ㄊㄧㄢ|ㄑㄧˋ`，供浮動注音條點擊跳轉）

#### B. Android IME 介面層（`:ime`）
1. **輸入框內分段視覺提示（`KeyboardWanderImeService.kt`）**
   * `setComposingText` 透過 `SpannableString` 為整段組字加標準底線，並對 `[active_segment_utf16_start, active_segment_utf16_end)` 套用主題強調色背景或加粗底線，讓使用者一眼看清「現在候選列對應哪幾個字」。
2. **候選列與 `[◄]` / `[►]` 雙模分流（`CandidateBarView.kt`）**
   * **組字中（`hasActiveComposing && syllableCount >= 2`）**：
     * 候選列左右兩側的 `[◄]` `[►]` 改為送出 `FK_KEY_MOVE_CURSOR`，直接切換組字內段落（不離開 `composing` 狀態）。
     * 第 1 格候選視情境呈現「整句預覽確認卡（帶 `✓` 標記）」，後面緊接游標所在段落的候選字詞（多字詞優先，單字在後）。
   * **無組字（`!hasActiveComposing`）**：維持原本送出 `DPAD_LEFT` / `DPAD_RIGHT` 移動輸入框游標。
3. **浮動注音條支援點擊段落跳轉**
   * 左上角浮動注音膠囊依 `segmented_reading_text` 渲染各音節，並高亮目前游標所在音節區間；輕觸任意音節即送出 `FK_KEY_MOVE_CURSOR` 跳過去改詞。

--------------------------------------------------------------------------------

## Part 3：首碼注音「前 1～2 字上下文習慣性關聯」（Context-Aware First-Symbol Association）

### 3.1 現行行為與斷層

目前專案雖已於 [keyboard_wander_engine.cpp:1521-1591](../../core-engine/src/keyboard_wander_engine.cpp#L1521-L1591) 實作 `predictNext()`（利用 `associated-phrases-v2.txt` 進行下一詞聯想），但存在三個明顯落差：

1. **一按注音就失去上下文**：`predictNext()` 僅在 `!hasActiveComposing` 時執行。只要使用者敲下第 1 個注音符號（例如前文是「台北」，現在按下 **`ㄐ`** 或 **`ㄏ`**），`hasActiveComposing` 立即變為 `true`，候選列切回純靜態 `Track B2` 單字頻率（只出「就、家、幾…」或「和、很、會…」），完全忽略游標前剛剛打過的「台北」。
2. **僅取前 1 字且未整合個人習慣**：現行 `predictNext()` 只截取 `preceding_utf8` 的最後 1 個字元（`last_char`），忽略前 2 字詞組（如「台北」、「台灣」、「非常」），且未納入個人長期習慣轉移統計。
3. **浪費既有詞庫的讀音欄位**：實測 [associated-phrases-v2.txt](../../android-app/app/src/main/assets/dicts/associated-phrases-v2.txt)（95,579 筆、`mmap` 零拷貝常駐）格式為 `台-ㄊㄞˊ-北-ㄅㄟˇ-火-ㄏㄨㄛˇ-車-ㄔㄜ-站-ㄓㄢˋ -4.7636`，**每一條關聯詞都已經內嵌每個中文字的精確注音讀音**，不需額外詞典或神經網路模型就能直接對下一字的注音首碼做精準過濾。

### 3.2 核心設計：三層零拷貝首碼上下文關聯管線

當使用者剛開始輸入注音（`raw_ascii_.size() == 1` 或處於尚未輸入聲調／第二音節之前的單首碼狀態，含大千 41／倚天 26／許氏 26／九宮格），依序合併以下三層資料來源：

1. **上下文快照擷取（`KeyboardWanderImeService.kt` → `core-engine`）**
   * **僅在組成起始第 1 鍵**（`!hasActiveComposing` → 第 1 碼）讀取 `ic.getTextBeforeCursor(6, 0)`，擷取游標前最後 2 個非空白 CJK 字元 `prev2`（如 `"台北"`）與最後 1 個字元 `prev1`（如 `"北"`），隨事件或專用狀態傳入 `KeyboardWanderEngine`（避免後續每鍵重複 IPC）。
   * **密碼與裝甲隔離**：`isPasswordField || armorActive` 時**傳入空字串**，既不讀取上下文、也不記錄任何個人習慣。

2. **第一層（最高權重）：個人 SQLCipher 習慣性連打轉移**
   * 於 `EncryptedUserDb` / `IUserDb` 新增輕量上下文計數索引（與現行 `boosts` 一同於啟動時非同步載入 Top-K 快取，零主執行緒阻塞）：
     * **2-字前文鍵**：`ns = "ctx2"`，key = `"<prev2>\x1f<first_sym>"` → `phrase`（例如 `"台北\x1fㄐ"` → `"捷運"` / `"市政府"`）。
     * **1-字前文鍵**：`ns = "ctx1"`，key = `"<prev1>\x1f<first_sym>"` → `phrase`。
   * **寫入時機**：每次上屏 `committed`（且前次上屏距今屬同一輸入欄位連續輸入，非密碼／裝甲態），提取上屏前 1～2 字與本次 `committed` 首字注音（`lookupReading` 或本次組成首碼），寫入非同步批次更新至 SQLCipher。
   * **保護原則**：前 2 字命中優先權高於前 1 字；只要使用者常在「非常」後面按 `ㄎ` 選「開心」，第 2 次起即自動頂至 Top-1。

3. **第二層：靜態 `AssociatedPhrasesV2` 前 2 字／前 1 字首碼過濾**
   * 查閱 `third_party/McBopomofo/Source/Engine/AssociatedPhrasesV2.cpp`：`findPhrases(c1, {})` 會以首字元前綴（如 `"台"`）回傳預排序的 `Phrase` 列表（每筆含 `value` 與 `readings` 陣列）。
   * **2-字前文精準比對**：取 `prev2` 首字 `c1` 呼叫 `lm_->findAssociatedPhrasesV2(c1, {})`（若開啟 OpenCC 簡體模式先轉繁），過濾同時滿足以下兩條件者：
     1. `phrase.value` 以 `prev2` 開頭（例如 `"台北"` → 命中 `"台北市"`、`"台北火車站"`、`"台北市長"`），並擷取剩餘後綴 `suffix`（`"市"`、`"火車站"`、`"市長"`）。
     2. `phrase.readings[2]`（第 3 字讀音）以使用者剛敲下的注音首碼 `first_sym` 開頭（例如按 `ㄏ` 命中 `"火車站"`、按 `ㄕ` 命中 `"市"` / `"市政府"` / `"市長"`）。
   * **1-字前文退階補位**：若 `prev2` 命中數不足（< 4 筆），再以 `prev1` 呼叫 `findAssociatedPhrasesV2(prev1, {})`，過濾 `phrase.readings[1]` 以 `first_sym` 開頭的後綴詞（如 `prev1 = "非"` 沒兩字時，或 `prev2 = "很開"` 退階查 `"開"` + `ㄒ` → `"心"`）。

4. **第三層（兜底）：既有單首碼常用字與簡拼（`Track B2` & `Shorthand`）**
   * 上下文關聯結果（最多取前 3～5 筆高分候選）排在最前方；後方**完整保留**原本依字頻排序的單音節漢字（例如打 `ㄏ` 仍找得到「好、很、會、和」），確保即使想打不構成詞的新句子也不會被關聯詞卡死。
   * **多碼繼續輸入即自動退場**：一旦使用者繼續敲第 2 碼（例如從 `ㄏ` 接成 `ㄏㄠˇ`）或補齊聲調，或點選上下文關聯詞直接上屏後，流程無縫銜接既有整句輸入，不產生任何額外狀態包袱。

--------------------------------------------------------------------------------

## Implementation Phasing & Target Files

### Phase A：C++ Core Engine 實作與基準驗證（`core-engine`）
* **異動檔案**：
  * [core-engine/include/keyboard_wander_core.h](../../core-engine/include/keyboard_wander_core.h)
  * [core-engine/src/keyboard_wander_engine.hpp](../../core-engine/src/keyboard_wander_engine.hpp)
  * [core-engine/src/keyboard_wander_engine.cpp](../../core-engine/src/keyboard_wander_engine.cpp)
  * [core-engine/src/user_db.hpp](../../core-engine/src/user_db.hpp)
  * [core-engine/tests/test_keyboard_wander_core.cpp](../../core-engine/tests/test_keyboard_wander_core.cpp)
* **驗收標準（WSL C++ Gates）**：
  * **按反容錯單測**：`ㄜㄓˋ` → Top-1「這」、`ㄠㄏˇ` → Top-1「好」、`ㄍㄤㄨ` → Top-1「光」、`ㄧㄒㄠˇ` →「小」與「一小」併存候選；且既有正常連打（`ㄓㄉㄠˋ`、`ㄧㄉㄧㄥˋ`）與簡拼（`ㄋㄕㄅㄕ`）零回歸。
  * **分段改詞單測**：輸入「今天天氣真好」後移動游標至第 0 音節點選「明天」→ `composing_text` 變為「明天天氣真好」且 `grid_` 未清空；再移至「真」改「珍」→ 按 Enter 一次輸出「明天天氣珍好」並正確紀錄片段學習。
  * **首碼上下文關聯單測**：前文 `"台北"` + 首碼 `ㄏ` →「火車站／火」進入 Top-3；前文 `"台北"` + 個人 `UserDb` 曾選 `"捷運"` 後，再次輸入 `"台北"` + 首碼 `ㄐ` →「捷運」躍居 Top-1；補打第 2 碼後正常退出首碼關聯；`armor_mode = 1` 時完全停用個人習慣讀取與寫入。
  * **Gate 1–4 維持全 PASS**：字準率 ≥ 現行基線、單鍵 `p99 < 300 µs`、0 KB 詞庫髒頁、0 網路符號。

### Phase B：Preferences、JNI 橋接與進階設定開關（`:ipc-contract` & `:core-ffi` & `:app-settings`）
* **異動檔案**：
  * [KeyboardWanderPrefs.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeyboardWanderPrefs.kt)（`CURRENT_SCHEMA_VERSION = 11`；新增 `zhuyinOrderTolerance: Boolean = true`、`zhuyinSegmentEditEnabled: Boolean = true`、`zhuyinFirstSymbolContextAssoc: Boolean = true`）
  * [EncryptedUserDb.kt](../../android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/EncryptedUserDb.kt)（支援 `ctx2` / `ctx1` 加密上下文習慣讀寫）
  * [keyboard_wander_jni.cpp](../../android-app/core-ffi/src/main/cpp/keyboard_wander_jni.cpp)
  * [NativeCoreEngine.kt](../../android-app/core-ffi/src/main/java/com/keyboardwander/coreffi/NativeCoreEngine.kt)
  * [AdvancedSettingsSection.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/AdvancedSettingsSection.kt) 與 [ZeroPiiDebugSection.kt](../../android-app/app-settings/src/main/java/com/keyboardwander/settings/ZeroPiiDebugSection.kt)

### Phase C：Android IME 介面與實機測試（`:ime`）
* **異動檔案**：
  * [KeyboardWanderImeService.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/KeyboardWanderImeService.kt)
  * [CandidateBarView.kt](../../android-app/ime/src/main/java/com/keyboardwander/ime/CandidateBarView.kt)
* **驗收標準**：
  * `./gradlew :ipc-contract:testDebugUnitTest :app-settings:testDebugUnitTest :app:assembleDebug :app:verifyStage0Isolation` 全數通過。
  * 實機（LINE / Chrome / 記事本）驗證：按反打字秒出正確字、長句內點擊分段切換改詞零閃爍且不誤送出、輸入前 1～2 字後僅按首碼注音即可直覺點選習慣接續詞（且密碼框／離線裝甲嚴格不學習不聯想）。
