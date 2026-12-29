# 10 — 開發者鍵盤手感測驗室（Dev Touch Lab）與人因觸控補償修正規格

> **狀態**：施工規格（Plan A `1 + 2`）
> **安全紅線**：完全遵守 `AGENTS.md` Zero-PII 憲法；一般使用者完全不可見，`:ime` 維持物理 0 連網／0 廣告／0 遙測。

---

## 一、背景與已定位之結構性根因

實測回報「按鍵感應不盡理想、很容易按到偏下方按鍵」，經盤點觸控管線定位出 4 項根因：

1. **視覺字心與幾何中心偏移（`CornerLegendLayoutMath.kt:181-185`）**：大千注音與英文鍵皆有右上副標，主字被向下推 `mainYOffset ≈ +1.8 ~ +3.0 dp`（並往左偏移）。人眼自然瞄準主字墨跡中心，加上拇指視差，落點靠近鍵帽下緣而容易跨進下方排。舊 `FullKeyboardCalibrationView` 未繪製右上副標且採單點慢瞄，無法反映連續盲打的實際落點。
2. **「雙拇指人因」預設垂直方向偏下（`KeyboardWanderPrefs.kt:177-180`）**：舊預設 `TOUCH_BIAS_PRESET_LEFT_Y = +3`、`RIGHT_Y = +3`（`+1.5 dp`），在 `KeyHitResolver` `effY = y + dy` 中會把觸控點再往下推 `+1.5 dp`。現行預設修正為 **`(-2, -4, +2, -4)`**（水平 `±1.0 dp`、垂直 **`↑ 往上補 2.0 dp`**），並於 Schema v27/v28 遷移原預設套用者。
3. **單一共用 3×4 網格與衰減上限**：大千 41 鍵有 4 排字鍵（第 1、2 排混入同中排）且與 4 排英文共用同網格；智慧檢測衰減 `0.65` 與 `±2.5 dp` 上限不足以補償較大垂直視差。
4. **缺乏真實連打幾何實測數據**：需於真實 `:ime` 鍵盤上量化 `ACTION_DOWN` vs `ACTION_UP`、8 方向鄰鍵誤觸、逐排與不同區塊切分（3×4 vs 4×4 vs 4×5）、前鍵轉移方向（Co-articulation），以及動態語境熱區潛力。

---

## 二、物理級 3 重鎖 Zero-PII 安全架構

`:ime` 僅於以下 **3 重條件全數成立** 且非密碼框／裝甲態／隱身態／已解鎖 CE 時，才寫入當次測驗室純幾何 Log：

1. **開發者模式已由 `*7533967#` 解鎖**：`prefs.pixelBoardDevUnlocked == true`（關閉開發者模式時，像素白板與鍵盤手感測驗室同步隱藏）。
2. **宿主套件為本 App 自身**：`EditorInfo.packageName == context.packageName`（`com.keyboardwander.ime`）。
3. **攜帶一次性測驗 Session Token**：`EditorInfo.privateImeOptions` 包含 `com.keyboardwander.ime.dev_touch_lab_session=<token>`（8..48 位 `[A-Za-z0-9_-]`）。

離開測驗畫面或切換至任何外部 App（LINE、Chrome、銀行等），`onStartInputView`／`onFinishInputView` 立即關閉錄製旗標，一般打字熱路徑 **0 I/O、0 記憶體配置、0 紀錄**。

暫存 Log 僅存於 CE 私有目錄 `filesDir/dev_touch_lab/`（`android:allowBackup="false"`），單場上限 `50,000` 筆 / `8 MB`，且自動清理超過 24 小時之舊檔。

---

## 三、跨模組元件設計

### 1. `:ipc-contract`
- `KeyboardWanderPrefs.kt`：
  - `TOUCH_BIAS_PRESET_LEFT_X = -2`、`TOUCH_BIAS_PRESET_LEFT_Y = -4`、`TOUCH_BIAS_PRESET_RIGHT_X = 2`、`TOUCH_BIAS_PRESET_RIGHT_Y = -4`（`↑ 往上補 2.0 dp`）。
  - `CURRENT_SCHEMA_VERSION = 30`（本規格遷移始於 v27/v28）：若 `schema < 27` 且 `(lx, ly, rx, ry) == (-3, +3, +3, +3)` 且無 12 區網格，自動遷移為 `(-2, -4, +2, -4)`。
- `DevTouchLabContract.kt`：
  - 3 重鎖驗證 `extractSessionToken(...)`。
  - 無外部相依純 Kotlin 序列化／反序列化：
    - `LayoutSnapshot`（`layoutSeq`, `mode`, `kbW`, `kbH`, `rowH`, `density`, `rowCount`, `hasNumberRow`, `keyGapDp`, `rowGapDp`, `heightPercent`, `keys: List<LayoutKeyGeom>`，每個按鍵含 `left/top/right/bottom` 與實際主字視覺中心 `visCx/visCy`）。
    - `TouchEventRecord`（`seq`, `tsMs`, `layoutSeq`, `mode`, `actionName`, `keyLabel`, `keyCode`, `keyIndex`, `keyRow`, `keyCol`, `rawDownX/Y`, `rawUpX/Y`, `effX/Y`, `keyLeft/Top/Right/Bottom`, `visCx/visCy`, `touchMajorPx/MinorPx`, `holdMs`, `dragDistPx`, `wasRetargeted`, `wasGapFallback`, `kbW/kbH/rowH/density`）。

### 2. `:ime`
- `KeyboardCanvasView.kt`：
  - `KeyBox` 記錄 `rowIdx`、`colIdx` 與（於測驗室啟用時）經 `CornerLegendLayoutMath.solve()` 算出的主字視覺中心 `visCenterX/Y`。
  - 新增 `DevTouchTelemetryListener`（僅 `devTouchLabActive == true` 時觸發），於 `ACTION_UP` 與快速雙指滾動 `ACTION_POINTER_DOWN` 上報完整按鍵幾何紀錄，並於 `rebuildKeyBoxes()` 上報 `LayoutSnapshot`。
- `KeyboardWanderImeService.kt`：
  - 於 `onStartInputView` 核驗 3 重鎖後綁定寫入器（跑在 `ioExecutor`，零主執行緒 I/O）；於 `onFinishInputView` 立即關閉。

### 3. `:app-settings`
- `TouchBiasCalibrationSection.kt`：修正「雙拇指人因」按鈕副標與垂直滑桿說明文案（明確標示「常按到下方鍵請往左調 ↑ 往上補」）。
- `DevTouchLabCorpus.kt`：
  - 無限制出題器，支援 4 種模式：**中文大千實戰詞**、**英文常用單字**、**中英交錯**、**全盤弱區平衡**。
  - 內建 ≥ 140 組台灣日常高頻中文詞（覆蓋全 37 注音＋4 聲調，附大千 41 鍵碼序列）與 ≥ 160 組英文高頻單字（覆蓋全 26 字母與跨排跳躍）。
- `DevTouchLabAnalyzer.kt`：
  - **混合對齊引擎**：
    - `wrongKey → ⌫ → rightKey` 立即認定為高置信度誤觸配對；
    - 英文序列對齊與大千注音序列對齊（容許省略一聲空白），距離 ≤ 1.8 鍵寬認定為鄰鍵誤觸，過遠離群值剔除以免污染統計。
  - **多維分析**：
    - 8 方向鄰鍵誤觸矩陣（`N / NE / E / SE / S / SW / W / NW`，凸顯下方 `S + SW + SE` 比例）；
    - 相對幾何中心 vs 相對視覺字心殘差（`dp` 與 `% keyH`）；
    - `ACTION_DOWN` vs `ACTION_UP` vs `Midpoint` 精準度比較；
    - 逐排（注音 5 排 / 英文 4 排）分開統計；
    - 區塊切分對比（3×4 vs 4×4 vs 4×5）；
    - 前鍵轉移方向（向下跳／同排／向上跳）分析；
    - Top 10 誤觸按鍵對。
  - **What-If 離線重播模擬器（留一交叉驗證 LOO-CV）**：
    - `M0`：目前設定（`effX/Y`）
    - `M1`：全域偏移＋視覺字心對齊（每語系 1 組偏移）
    - `M2`：分排獨立偏移（Per-Row）
    - `M3a`：現行 3×4（12 區，中英獨立）
    - `M3b`：更細分區塊（注音 4×4 / 4×5 ＋ 英文 3×4）
    - `M4`：最佳幾何模型＋模擬語境合法鍵微幅邊緣重力（`1.5 dp`）
    - 同步產出可一鍵套用的 12 區 `TouchBias` 建議值（附套用前備份與一鍵還原）與結構化 JSON 報告。
- `DevTouchLabActivity.kt`（`exported="false"`、`FLAG_SECURE`、`HIDE_NON_SYSTEM_OVERLAY_WINDOWS`）：
  - 進場強制檢查 `pixelBoardDevUnlocked`，未解鎖立即結束。
  - 上半部無限出題輸送帶＋真實 `EditText`（帶一次性 `privateImeOptions`），下方呼叫真實 `Keyboard-Wander` 系統鍵盤。
  - 點「結束並分析」呈現完整圖表（Canvas 8 向誤觸羅盤＋區塊向量熱圖）、M0–M4 重播比較表、逐排與 Top 10 誤觸表、一鍵套用／還原建議補償、以及一鍵複製／匯出 JSON 報告。
- `AdvancedSettingsSection.kt`：於進階設定同步受 `*7533967#` 控制的開發者區塊露出「鍵盤手感測驗室（開發者模式）」入口。
