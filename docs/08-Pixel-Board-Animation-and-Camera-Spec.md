# 像素白板（`:pixel-board`）動畫製作規範、256 基本色碼、虛擬攝影機與照片轉像素工作流

> **文件定位**：本文件為 **鍵盤漫遊（Keyboard-Wander）** `kw-pixel-v1` 聲明式黑白液晶／256 基本色碼點陣動畫（空白鍵 Casio LCD 彩蛋）的完整製作與技術規格手冊，供創作者、維運後台「像素畫板工作室」與 AI／自動化轉檔腳本對照使用。
> **單一真理來源**：[kw-pixel-v1.schema.json](../shared/pixel-board/kw-pixel-v1.schema.json)、[PixelColor256.kt](../android-app/pixel-board/src/main/java/com/keyboardwander/pixelboard/PixelColor256.kt)、[PixelPackModels.kt](../android-app/pixel-board/src/main/java/com/keyboardwander/pixelboard/PixelPackModels.kt)、[PixelPackParser.kt](../android-app/pixel-board/src/main/java/com/keyboardwander/pixelboard/PixelPackParser.kt)、[PixelKeycapRenderer.kt](../android-app/pixel-board/src/main/java/com/keyboardwander/pixelboard/PixelKeycapRenderer.kt)、[worker.js](../admin-console/src/worker.js)、[pixel-studio.js](../admin-console/public/pixel-studio.js)。

> [!IMPORTANT]
> 內建安全動畫包（`safe-v1`）自 `v1.5.64 / schema 32` 起預設於本機離線啟用（獨立 25% 機率觸發）；開發者解鎖模式、自訂 JSON 匯入與雲端推播接收仍維持隱藏且預設關閉，且**兩者一律不寫入公開官網或商店文案**。本規格嚴格遵守 **零程式碼、零聯網、零 Bitmap、零 `onDraw` 記憶體配置** 與 **密碼框／裝甲態／隱身模式自動停用** 等專案安全憲法。

---

## 1. 完整格式規範與硬性數值上限（`kw-pixel-v1`）

### 1.1 根物件欄位（`additionalProperties: false`）

| 欄位 | 必填 | 型別／格式 | 上限／規則 | 說明 |
| :--- | :---: | :--- | :--- | :--- |
| `schema` | 是 | `string` | 固定 `"kw-pixel-v1"` | 格式版本識別碼 |
| `pack_id` | 是 | `string` | `^[a-z0-9][a-z0-9-]{1,47}$`（不可含前後空白） | 圖包唯一識別碼（R2 檔名用） |
| `version` | 是 | `string` | `^[0-9]+\.[0-9]+\.[0-9]+$`（SemVer） | 不可覆寫已發布版本（R2 不可變） |
| `title` | 是 | `string` | `1..64` 字元，不可含前後空白 | 圖包標題 |
| `description` | 否 | `string` | `<= 200` 字元 | 圖包簡介 |
| `author` | 否 | `string` | `<= 48` 字元 | 作者名稱 |
| `license` | 否 | `string` | `<= 48` 字元 | 授權標示（如 `MIT` / `CC0-1.0`） |
| `default_grid` | 否 | `object` | 僅允許 `cols`, `rows` | 新增圖案時的預設畫布尺寸 |
| `items` | 是 | `array` | `1..200` 組 | 像素動畫條目陣列 |
| **整包檔案大小** | — | UTF-8 JSON | **`<= 1,048,576 bytes`（1 MiB）** | 超過會被工作室、Worker 與 App 拒收 |

### 1.2 單張圖案 `items[]` 欄位（`additionalProperties: false`）

| 欄位 | 必填 | 型別／範圍 | 預設值 | 說明 |
| :--- | :---: | :--- | :--- | :--- |
| `id` | 是 | `^[a-z0-9_]{1,48}$`（圖包內唯一） | — | 圖案識別碼 |
| `name` | 是 | `string`（`1..48`，禁前後空白） | — | 顯示名稱 |
| `category` | 否 | `greeting` / `festival` / `yijing` / `mood` / `food` / `custom` | `"custom"` | 分類標籤 |
| `triggers` | 是 | `string[]`（`1..16` 個，每個 `1..16` 字元，禁重複、禁前後空白） | — | 尾碼匹配觸發詞（不分英文大小寫，最長尾碼優先） |
| `cols` | 是 | `int`（**`3..96`**） | — | 畫布寬度（像素欄數） |
| `rows` | 是 | `int`（**`3..96`**） | — | 畫布高度（像素列數） |
| **單幀總格數** | — | **`cols × rows <= 4,096`** | — | 例如 `96×32`、`32×96`、`64×64` 皆合法；`96×96`（9,216）會被拒收 |
| `fps` | 否 | `int`（`1..12`） | `4` | 影格切換速度（無運鏡或有運鏡皆生效） |
| `duration_ms` | 否 | `int`（`600..60000`） | `2200` | 圖包預設播放毫秒數（使用者設定「常駐」時改由空白鍵結束） |
| `loop` | 否 | `boolean` | `true` | 多影格是否循環播放 |
| `pixel_style` | 否 | `lcd_square` / `lcd_round` / `matrix_dot` | `"lcd_square"` | 像素點形狀：方點／圓角方點／圓點 |
| `palette` | 否 | `object`（`1..64` 組 `單一ASCII符號 -> 0..255` 整數） | 省略（純黑白） | 選填 **xterm-256 基本色碼調色盤**；詳見第 1.4 節 |
| `frames` | 是 | `string[][]`（`1..16` 格；每格 `rows` 列，每列恰為 `cols` 字元） | — | `.`＝暗點（液晶底）、`#`＝跟隨主題單色墨點、或 `palette` 已定義符號 |
| `camera` | 否 | `object`（詳見第 3 節） | 無 | 選填聲明式虛擬攝影機（Zoom In / Pan / Zoom Out） |
| `en_variant` | 否 | `{ cols, rows, frames }`（共用本條目 `palette`，同 `3..96` 與 `<= 4,096` 規則） | 沿用主版 | 選填英文寬空白鍵專屬畫布；省略時自動沿用主版置中鋪滿 |

### 1.4 256 基本色碼調色盤規範（`palette`，向下相容純黑白）

為讓像素畫在維持極低檔案體積與 `onDraw` **零記憶體配置（O(1) 128 格 ASCII LUT）**的前提下呈現繽紛色彩（如紅愛心、黃金獎盃、彩色煙火），`items[]` 支援選填 **`palette`** 欄位，採用業界通用的 **標準 xterm-256 色碼表（`0..255`）**：

- **色碼結構（`0..255`）**：
  - `0..15`：16 種經典系統／高亮 ANSI 色（`9=#FF0000` 紅、`10=#00FF00` 綠、`11=#FFFF00` 黃、`12=#0000FF` 藍、`15=#FFFFFF` 白等）。
  - `16..231`：6×6×6 RGB 色立方（每通道 6 階 `[0, 95, 135, 175, 215, 255]`，公式 `16 + 36×r + 6×g + b`）。
  - `232..255`：24 階平滑灰階（`v = 8 + (idx - 232) × 10`，由 `#080808` 到 `#EEEEEE`）。
- **常用精選色碼速查表**：
  - 鮮紅 `196`（`#FF0000`）｜柔粉 `211`（`#FF87AF`）｜暖橘 `208`（`#FF8700`）｜亮黃 `226`（`#FFFF00`）
  - 亮綠 `46`（`#00FF00`）｜翠綠 `35`（`#00AF5F`）｜湖青 `51`（`#00FFFF`）｜天藍 `39`（`#00AFFF`）
  - 寶藍 `27`（`#005FFF`）｜亮紫 `135`（`#AF5FFF`）｜棕咖 `130`（`#AF5F00`）｜純白 `231`（`#FFFFFF`）｜純黑 `16`（`#000000`）
- **符號與安全約束（Fail-Closed）**：
  - `.` 永久保留為「暗點／液晶底」，`#` 永久保留為「跟隨鍵盤主題的預設單色墨點」（可與彩色符號自由混用）。
  - `palette` 的每個 key 必須是單一 ASCII 符號（正規式 `^[A-Za-z0-9!@$%^&*+=?_~-]$`），每個 value 必須為 `0..255` 整數；單張圖案上限 **64 色**。
  - 若省略 `palette`，`frames` 與 `en_variant.frames` 僅允許 `.` 與 `#`（100% 相容舊版單色圖包）；若宣告了 `palette`，`frames` 中出現任何未在 `palette` 定義的字元一律拒收；`palette` 不可為空物件 `{}`。

```json
{
  "id": "red_heart",
  "name": "紅愛心",
  "category": "mood",
  "triggers": ["愛心", "喜歡", "heart"],
  "cols": 9,
  "rows": 8,
  "fps": 3,
  "duration_ms": 2400,
  "loop": true,
  "pixel_style": "lcd_round",
  "palette": { "R": 196, "P": 211, "W": 231 },
  "frames": [
    [
      ".RR...RR.",
      "RWPR.RRRR",
      "RPRRRRRRR",
      "RRRRRRRRR",
      ".RRRRRRR.",
      "..RRRRR..",
      "...RRR...",
      "....R...."
    ]
  ]
}
```

### 1.3 最小合法範例（含大畫布虛擬運鏡）

```json
{
  "schema": "kw-pixel-v1",
  "pack_id": "demo-camera-v1",
  "version": "1.0.0",
  "title": "大畫布運鏡示範包",
  "license": "CC0-1.0",
  "items": [
    {
      "id": "tall_tower",
      "name": "高塔揭示",
      "category": "custom",
      "triggers": ["高塔", "tower"],
      "cols": 32,
      "rows": 64,
      "fps": 4,
      "duration_ms": 4200,
      "loop": true,
      "pixel_style": "lcd_square",
      "frames": [
        ["................................", "...............##..............."]
      ],
      "camera": {
        "loop": false,
        "keyframes": [
          { "at_ms": 0,    "cx": 0.5, "cy": 0.86, "zoom": 4.6 },
          { "at_ms": 2700, "cx": 0.5, "cy": 0.14, "zoom": 4.6 },
          { "at_ms": 4200, "cx": 0.5, "cy": 0.50, "zoom": 1.0 }
        ]
      }
    }
  ]
}
```
*(上例 `frames` 為節錄示意；實際使用時每格列數須嚴格等於 `rows`。)*

---

## 2. 空白鍵比例與推薦畫布尺寸表

手機空白鍵物理顯示比例大致為 **橫寬 ≈ `2.33 : 1`（注音鍵）** 至 **`3.8 : 1`（英文寬鍵）**。請依構圖方向挑選尺寸：

| 類型 | 推薦尺寸 (`cols × rows`) | 單幀格數 | 單幀 JSON 大小 | 適合題材與呈現方式 |
| :--- | :--- | :---: | :---: | :--- |
| **經典小圖（無運鏡）** | `16 × 8`、`16 × 10`、`20 × 9` | `128–180` | `~0.25 KB` | 簡潔符號、動物、圖示，直接清晰鋪滿 |
| **英文寬鍵專屬** | `32 × 8`、`32 × 10`（放 `en_variant`） | `256–320` | `~0.4 KB` | 橫幅英文單字、長型機車／列車 |
| **超寬長卷（左右橫移）** | `64 × 20`、`80 × 24`、`96 × 32` | `1,280–3,072` | `~1.5–3.4 KB` | 風景天際線、跑馬標語、故事橫卷（配合 `左→右` 或 `右→左` 運鏡） |
| **正方大圖（細緻特寫）** | `48 × 48`、`64 × 64` | `2,304–4,096` | `~2.5–4.5 KB` | 徽章、肖像、建築正面（`Zoom In` 局部掃描 → `Zoom Out` 全景） |
| **偏高直幅（上下掃描）** | `32 × 48`、`32 × 64`、`40 × 64` | `1,536–2,560` | `~1.7–2.9 KB` | 聖誕樹、火箭、高塔、直排書法（`上→下` 或 `下→上` 揭示） |
| **極長直條（電影滾捲）** | `32 × 96` | `3,072` | `~3.4 KB` | 強烈建議**停在局部特寫亮點收尾**，因 `zoom = 1.0` 全覽時點陣極細 |

> [!TIP]
> 在單幀 `<= 4,096` 格前提下，若希望把一個圖包控制在 `1 MiB` 內，單圖 `64×64` 建議控制 **1–4 影格**；若需要 8–16 格流暢逐幀動畫，建議用 `16×10`～`32×16` 尺寸。

---

## 3. 聲明式虛擬攝影機（`camera`）運鏡規格與時序

### 3.1 `camera` 物件與關鍵影格欄位（`additionalProperties: false`）

| 欄位 | 必填 | 型別／範圍 | 預設 | 說明 |
| :--- | :---: | :--- | :--- | :--- |
| `camera.loop` | 否 | `boolean` | `false` | `false`：播完停在最後一鏡等待空白鍵或計時結束；`true`：循環重播整段運鏡 |
| `camera.keyframes` | 是 | `array`（`2..12` 個） | — | 關鍵影格陣列，引擎自動做 `easeInOutCubic` 平滑補間 |
| `keyframes[].at_ms` | 是 | `int`（`0..60000`） | — | 必須**單調不遞減**（`kf[i].at_ms >= kf[i-1].at_ms`） |
| `keyframes[].cx` | 是 | `number`（`0.0..1.0`） | — | 鏡頭水平中心（`0`＝最左、`0.5`＝正中、`1`＝最右） |
| `keyframes[].cy` | 是 | `number`（`0.0..1.0`） | — | 鏡頭垂直中心（`0`＝最頂、`0.5`＝正中、`1`＝最底） |
| `keyframes[].zoom` | 是 | `number`（`1.0..8.0`） | — | `1.0`＝整張圖縮小塞入空白鍵；`> 1.0`＝放大細看局部 |

### 3.2 撐滿空白鍵寬度／高度的 `zoom` 速算公式

設空白鍵注音區比例 `A_space ≈ 2.33`（英文寬鍵 `≈ 3.8`），畫布為 `cols × rows`：
- **偏高圖（想讓寬度剛好撐滿空白鍵，做上下捲動）**：
  `zoom ≈ A_space × rows / cols`（夾限於 `1.0..8.0`）
  - 例：`32 × 64` → `2.33 × 64 / 32 ≈ 4.66×`
  - 例：`32 × 96` → `2.33 × 96 / 32 ≈ 6.99×`
- **超寬圖（想讓高度剛好撐滿空白鍵，做左右橫移）**：
  `zoom ≈ cols / (rows × A_space)`（通常建議取 **`2.2× ~ 3.5×`**）
  - 例：`96 × 32` 預設取 `2.4× ~ 3.0×` 即可在空白鍵上清晰橫移瀏覽細節。
- **渲染器邊界保護**：當放大後的像素寬／高大於視窗時，引擎自動將 `originX / originY` 夾在畫布邊緣內，絕不會滑出空白黑邊；縮小時自動置中。

### 3.3 播放生命週期（CRT 開關機 × 常駐 × 1B 轉台）

```mermaid
flowchart LR
    T["輸入命中觸發詞"] --> C{"目前是否播放中？"}
    C -- "否（待機）" --> OPEN["CRT 開機 230ms<br/>光點 → 橫線 → 展開"]
    C -- "是（含常駐）" --> SW["1B 轉台關機 190ms<br/>覆蓋最新目標 · 零佇列"] --> OPEN
    OPEN --> PLAY["運鏡與逐幀播放<br/>camera: ~42 FPS (24ms tick)"]
    PLAY --> END{"停止模式"}
    END -- "常駐（預設，-1）" --> HOLD["單格或非循環運鏡結束後<br/>停在最後一鏡（0% 耗電）"]
    HOLD -- "按空白鍵 / 切模式 / 收鍵盤" --> CLOSE["CRT 關機 230ms<br/>收束橫線 → 光點熄滅"]
    END -- "固定秒數（1–60s）" --> CLOSE
```

> **省電特性**：在「常駐模式」且 `camera.loop == false`、`frames.size == 1` 時，運鏡抵達最後一鏡後 `nextTickDelayMs()` 會直接回傳 `-1L` 停止定時器，待機耗電與 CPU 佔用歸零。

---

## 4. 標準動畫製作與上架工作流

### 4.1 推薦使用工具
- **維運後台「像素畫板工作室」**（`https://keyboardwander-admin.kiliancraft.com/pixel-studio.html`）
  1. **設定畫布尺寸**：填入 `cols` / `rows`（或一鍵點選 `16×8`、`32×8`、`96×32`、`48×48`、`32×64`、`32×96`）。
  2. **繪製主版（注音空白鍵）與 256 色調色盤**：支援畫筆／橡皮擦／**吸管**、洋蔥皮、上下左右微移、鏡像、反白、`Ctrl+Z` 復原與最多 16 影格。畫布上方提供 **「256 基本色快選條」** 與 **「展開完整 256 色盤（16 基本色＋216 RGB 色立方＋24 灰階）」**，點擊任一色即自動配發符號寫入 `palette`；點「清理未用色」可移除畫布上已擦掉的色碼。
  3. **（選用）建立英文寬版 `en_variant`**：切至「英文空白鍵」分頁點「+ 建立英文寬版」獨立精修；若不需要則保留沿用主版。
  4. **（大圖選用）開啟虛擬攝影機**：勾選 **「啟用虛擬攝影機運鏡」**，可一鍵套用 5 組範本（`上→下→全景`、`下→上→全景`、`左→右→全景`、`右→左→全景`、`特寫置中→全景`），也可勾選 **「畫布拖曳鏡頭紅框」** 直接用滑鼠調整每個關鍵影格的對準中心。
  5. **即時驗證**：確認右側 **注音／英文空白鍵切換**、**`▶ CRT 開關機`** 與 **「空白鍵液晶觸發實測」** 效果，且下方格式驗證顯示 **`PASS`**（含檔案大小 `< 256 KB`）。
  6. **匯出或發布**：
     - 本機測試：按 **「匯出 `.kwpixel.json`」** → 傳到手機於隱藏像素白板設定頁匯入。
     - 雲端推播：按 **「上傳推送至 R2」**（需確保 `version` 為全新 SemVer）→ **「帶入推播草稿 →」** → 離線 `fk_signer` 雙簽 Manifest 後發布。

---

## 5. 照片／插圖轉黑白點陣像素工作流

照片轉成 Casio 單色液晶（只有 `.` 與 `#` 兩色）最容易失敗的地方是「**直接縮小變一團黑**」。請依照以下 **5 步驟** 處理：

### 步驟 1：選圖與裁切構圖
- 優先選**主體輪廓分明、背景乾淨、高對比**的照片（剪影、Logo、寵物大頭、建築線條最佳）。
- 避開複雜雜景或細碎樹葉背景；先裁切掉多餘留白，讓主體佔畫面 **70%–85%**。
- 對應比例裁切：寬風景 → `3:1`（`96×32`）；人物／徽章 → `1:1`（`48×48` 或 `64×64`）；大樓／全身 → `1:2` 或 `1:3`（`32×64` / `32×96`）。

### 步驟 2：去背與增強對比（灰階前處理）
- 先轉為灰階（Luminance），將背景壓白（或壓黑）並適度提高對比（`Contrast 1.3–1.8×`）與邊緣銳化（Unsharp Mask）。
- 在小尺寸（如 `32×32`）下，**「線條粗細 ≥ 2 格的簡化輪廓」遠比還原細節更清晰**。

### 步驟 3：縮圖採樣（避免模糊鋸齒）
- 照片縮圖先用 `LANCZOS` / `AREA` 縮到目標 `cols × rows`（保留灰階過渡）；
- 若原圖本身已是像素畫／線稿，改用 **`NEAREST`（最近鄰）** 避免模糊。

### 步驟 4：二值化策略選擇（`.` 與 `#`）

| 方法 | 適用素材 | 效果與注意事項 |
| :--- | :--- | :--- |
| **固定／自適應閾值（Threshold）** | Logo、文字、簡筆插畫、剪影、Q 版角色 | 線條最乾淨；需視圖調整閾值（常見 `110–150`），注意反相（亮底黑字 vs 黑底白字） |
| **Bayer 4×4 有序抖動（Ordered Dither）** | 復古液晶海報、建築灰階、風景漸層 | 最像經典 **Game Boy / Casio LCD 網點質感**，動畫穩定不閃爍 |
| **Floyd-Steinberg 誤差擴散抖動** | 人像、寵物照片、寫實靜物 | 灰階層次最豐富，但**單格尺寸 < 3 px 時易顯雜訊**，不建議搭配多幀動畫（易閃） |

> [!TIP]
> 在淺色海鹽薄荷／Casio 灰綠底上，`#` 會繪製成**深色墨點**（類似液晶通電變黑），因此預設應讓「**原圖暗部 → `#`、亮部 → `.`**」。若想做發光剪影反白效果（如深海靜青主題），再加 `--invert`。

### 步驟 5：清理孤點 → 匯入工作室微調
1. 把轉換出來的 JSON 匯入「像素畫板工作室」；
2. 用橡皮擦清除邊緣多餘的 **1 格孤立雜點**，補粗斷掉的眼睛、輪廓線與關鍵特徵；
3. 套用 `camera` 運鏡範本，在右側空白鍵視窗實看是否清楚辨識，確認 `PASS` 後匯出。

### 附錄：可直接執行的本機 Python 轉檔腳本（Pillow）

> 執行環境：需安裝 `pip install pillow`（純本機離線執行，絕不上傳任何照片至外部伺服器）。

```python
#!/usr/bin/env python3
"""將本機照片/圖片離線轉換為 Keyboard-Wander kw-pixel-v1 JSON 圖包。"""
import argparse, json
from pathlib import Path
from PIL import Image, ImageEnhance, ImageOps

BAYER_4X4 = (
    (0, 8, 2, 10),
    (12, 4, 14, 6),
    (3, 11, 1, 9),
    (15, 7, 13, 5),
)

def to_pixel_rows(img: Image.Image, cols: int, rows: int, mode: str,
                  threshold: int, contrast: float, invert: bool, near: bool) -> list[str]:
    gray = ImageOps.exif_transpose(img).convert("L")
    if contrast != 1.0:
        gray = ImageEnhance.Contrast(gray).enhance(contrast)
    if invert:
        gray = ImageOps.invert(gray)
    # 等比例裁切填滿目標画布
    resample = Image.Resampling.NEAREST if near else Image.Resampling.LANCZOS
    fitted = ImageOps.fit(gray, (cols, rows), method=resample, centering=(0.5, 0.5))

    if mode == "floyd":
        bw = fitted.convert("1", dither=Image.Dither.FLOYDSTEINBERG)
        px = bw.load()
        return ["".join("#" if px[c, r] == 0 else "." for c in range(cols)) for r in range(rows)]

    px = fitted.load()
    out = []
    for r in range(rows):
        line = []
        for c in range(cols):
            val = px[c, r]
            if mode == "bayer":
                t = (BAYER_4X4[r & 3][c & 3] + 0.5) * (255.0 / 16.0)
                on = val < t
            else:
                on = val < threshold
            line.append("#" if on else ".")
        out.append("".join(line))
    return out

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("image", help="輸入圖片路徑（PNG/JPG/WEBP）")
    ap.add_argument("--out", default="photo-pack.kwpixel.json")
    ap.add_argument("--pack-id", default="photo-demo-v1")
    ap.add_argument("--item-id", default="photo_item")
    ap.add_argument("--name", default="照片轉像素")
    ap.add_argument("--triggers", default="照片,photo")
    ap.add_argument("--cols", type=int, default=64)
    ap.add_argument("--rows", type=int, default=32)
    ap.add_argument("--mode", choices=["threshold", "bayer", "floyd"], default="bayer")
    ap.add_argument("--threshold", type=int, default=128)
    ap.add_argument("--contrast", type=float, default=1.4)
    ap.add_argument("--invert", action="store_true")
    ap.add_argument("--nearest", action="store_true", help="原圖已為像素畫時使用")
    ap.add_argument("--with-camera", choices=["none", "top_down", "bottom_up", "left_right"], default="none")
    args = ap.parse_args()

    if not (3 <= args.cols <= 96 and 3 <= args.rows <= 96 and args.cols * args.rows <= 4096):
        raise SystemExit(f"尺寸超界：{args.cols}x{args.rows}（需 3..96 且總格數 <= 4096）")

    img = Image.open(args.image)
    frame = to_pixel_rows(img, args.cols, args.rows, args.mode,
                          args.threshold, args.contrast, args.invert, args.nearest)
    item = {
        "id": args.item_id,
        "name": args.name,
        "category": "custom",
        "triggers": [t.strip() for t in args.triggers.split(",") if t.strip()],
        "cols": args.cols,
        "rows": args.rows,
        "fps": 4,
        "duration_ms": 4200 if args.with_camera != "none" else 2400,
        "loop": True,
        "pixel_style": "lcd_square",
        "frames": [frame],
    }
    if args.with_camera == "top_down":
        z = round(min(7.5, max(1.8, 2.33 * args.rows / args.cols)), 2)
        item["camera"] = {"loop": False, "keyframes": [
            {"at_ms": 0, "cx": 0.5, "cy": 0.14, "zoom": z},
            {"at_ms": 2700, "cx": 0.5, "cy": 0.86, "zoom": z},
            {"at_ms": 4200, "cx": 0.5, "cy": 0.5, "zoom": 1.0},
        ]}
    elif args.with_camera == "bottom_up":
        z = round(min(7.5, max(1.8, 2.33 * args.rows / args.cols)), 2)
        item["camera"] = {"loop": False, "keyframes": [
            {"at_ms": 0, "cx": 0.5, "cy": 0.86, "zoom": z},
            {"at_ms": 2700, "cx": 0.5, "cy": 0.14, "zoom": z},
            {"at_ms": 4200, "cx": 0.5, "cy": 0.5, "zoom": 1.0},
        ]}
    elif args.with_camera == "left_right":
        z = round(min(5.0, max(2.0, args.cols / max(args.rows * 2.1, 1))), 2)
        item["camera"] = {"loop": False, "keyframes": [
            {"at_ms": 0, "cx": 0.14, "cy": 0.5, "zoom": z},
            {"at_ms": 2700, "cx": 0.86, "cy": 0.5, "zoom": z},
            {"at_ms": 4200, "cx": 0.5, "cy": 0.5, "zoom": 1.0},
        ]}

    pack = {
        "schema": "kw-pixel-v1",
        "pack_id": args.pack_id,
        "version": "1.0.0",
        "title": args.name,
        "license": "CC0-1.0",
        "items": [item],
    }
    raw = json.dumps(pack, ensure_ascii=False, indent=2)
    size = len(raw.encode("utf-8"))
    if size > 1_048_576:
        raise SystemExit(f"超過 1 MiB 上限：{size} B")
    Path(args.out).write_text(raw, encoding="utf-8")
    print(f"OK: {args.out} ({size} B, {args.cols}x{args.rows}, mode={args.mode})")

if __name__ == "__main__":
    main()
```

使用範例：
```bash
# 偏高大樓／直幅照片（上到下掃描後拉遠全景）
python photo_to_kwpixel.py tower.jpg --cols 32 --rows 64 --mode bayer --with-camera top_down --triggers "台北101,101"

# 超寬風景照（左到右橫移後全景）
python photo_to_kwpixel.py skyline.jpg --cols 96 --rows 32 --mode bayer --with-camera left_right --triggers "風景,skyline"

# 高對比 Logo（閾值法，無運鏡）
python photo_to_kwpixel.py logo.png --cols 24 --rows 10 --mode threshold --threshold 140 --triggers "logo"
```

---

## 6. 常見注意事項、效能守則與避坑清單

1. **嚴格禁止未允許欄位與前後空白**：`additionalProperties: false` 在 Schema、Android `PixelPackParser`、Worker 與工作室四處同步強制；`title`、`id`、`name`、`pack_id`、`version`、`triggers[]` 若有前後空白一律拒收。
2. **極限縮小時的顯示最佳化**：當 `cell < 2.2 px`（例如 `32×96` 縮至 `zoom = 1.0` 全景）時，渲染器會自動略過暗點網格只繪製 `#` 亮點，維持單幀 `< 300 µs` 並避免畫面一片灰霧；因此極細高圖請避免全黑背景。
3. **版本不可變（R2 Immutable）**：推送至 R2 的 `packs/pixel/<pack_id>-v<version>.kwpixel.json` 採 Fail-Closed 不可變鎖定；只要修改哪怕 1 格像素，都必須遞增 `version`（例如 `1.0.0` → `1.0.1`），否則後台回傳 `409 version_already_published_immutable`。
4. **避免過度頻繁的觸發詞**：不要把常見單字（如「的」、「我」、「a」、「e」）設為觸發詞，以免打字時空白鍵不斷觸發 1B 轉台動畫。建議使用 **2–6 字名詞或特定片語**（最長尾碼優先比對）。
5. **裝置版本相容提醒**：`96×96（<= 4,096 格）` 與 `camera` 欄位自下一個含此提交（`e0953ce`）的 Android 版本起完整生效；舊版 App（`<= v1.5.36`）僅接受 `32×12` 且無 `camera` 欄位，發布大畫布圖包前請確認目標裝置已升級。
6. **商業授權與隱私合規**：
   - 公開發布／推送的圖包必須具備明確可商用授權（如自繪 `CC0-1.0` / `MIT`），避免侵權商標或受版權保護角色。
   - **不可**在公開官網或商店文案洩漏隱藏解鎖碼或開發者功能細節；**不可**把他人個人照片轉成雲端推播圖包。

---

## 7. 交付前快速檢核表（Checklist）

- [ ] JSON 通過 `shared/pixel-board/kw-pixel-v1.schema.json` 且工作室顯示 **`PASS`**
- [ ] `cols`、`rows` 介於 `3..96`，單幀 `cols × rows <= 4,096`，總檔 `<= 1 MiB`
- [ ] 若為彩色圖案：`palette` 鍵值符合 `1..64` 個單一 ASCII 符號 → `0..255` 整數，且 `frames` / `en_variant.frames` 無未定義符號；純單色則省略 `palette`
- [ ] `triggers` 無重複、無前後空白、非高頻單字
- [ ] 若含 `camera`：`2..12` 關鍵影格、`at_ms` 單調不遞減、`cx/cy ∈ [0,1]`、`zoom ∈ [1,8]`
- [ ] 若含 `en_variant`：已於工作室右側切換「英文寬空白鍵」確認比例不裁切
- [ ] 已播放 **`▶ CRT 開關機`** 與 **「空白鍵液晶觸發實測」**，確認縮放流暢、色彩清晰且無孤立雜點
- [ ] 若發布雲端 R2：`version` 已遞增且授權標示正確、無個資或侵權內容

---

## 8. 直接貼給 AI 的動畫製作 Prompt 模板

> **最佳做法**：把本檔案（`docs/08-Pixel-Board-Animation-and-Camera-Spec.md`）整份附上給 AI，再貼上下列任一模板填空即可。產出後直接匯入後台 **像素畫板工作室**，若驗證亮綠燈 **`PASS`** 且右側預覽效果滿意就能立刻匯出或推播。

### 模板 A：從文字主題生成單色或 256 彩色點陣動畫（含選用運鏡）

```text
請嚴格依照附件 docs/08-Pixel-Board-Animation-and-Camera-Spec.md 的 kw-pixel-v1 規範，幫我製作一組空白鍵點陣動畫 JSON。

【製作需求】
- pack_id：<小寫英數與連字號，例如 my-cute-pack-v1>
- version：1.0.0
- title：<圖包標題>
- 圖案名稱 name：<顯示名稱>
- id：<小寫英數與底線>
- 觸發詞 triggers：<2–4 個 2–6 字詞，避免高頻單字>
- 色彩模式：<純單色（省略 palette，僅用 . 與 #） / 256 彩色（使用 palette 對應標準 xterm-256 色碼 0..255，例紅愛心 {"R":196,"P":211,"W":231}）>
- 畫布尺寸 cols × rows：<例如 16×10、32×64（偏高）、96×32（超寬）或 48×48（方圖）>
- 影格數 frames：<1..16，建議簡單圖 2–6 格、大圖 1–2 格>
- fps：<1..12>｜duration_ms：<600..60000>｜loop：<true/false>
- pixel_style：<lcd_square / lcd_round / matrix_dot>
- 運鏡 camera：<不需要則填「無」；需要則指定「上→下→全景 / 下→上→全景 / 左→右→全景 / 特寫置中→全景」>
- 畫面主題描述：<具體描繪造型、配色重點與每一格的動作變化>

【硬性輸出限制（違反任一項 App 會拒收）】
1. 僅輸出合法純 JSON（不可夾雜註解、尾隨逗號或省略號）。
2. 嚴格遵守 additionalProperties: false，不可自創未列出的欄位。
3. 所有識別碼／名稱／triggers 不可含前後空白，triggers 不可重複。
4. cols 與 rows 須介於 3..96，且 cols * rows <= 4096；每格陣列長度嚴格等於 rows，每列字串長度嚴格等於 cols。
5. 色彩規則：'.' 為暗點、'#' 為跟隨主題單色墨點；若使用彩色，須在 items[].palette 定義 1..64 組「單一 ASCII 符號 (^[A-Za-z0-9!@$%^&*+=?_~-]$) -> 0..255 標準 xterm-256 整數色碼」，且 frames / en_variant.frames 不可出現未定義符號；純單色請勿寫空的 palette: {}。
6. 若含 camera：keyframes 須 2..12 個、at_ms 單調不遞減（0..60000）、cx/cy ∈ [0, 1]、zoom ∈ [1, 8]。
7. 輸出前請自行逐列核對字串長度、列數、色碼符號與總格數，並回報檢查結果。
```

### 模板 B：提供照片／圖片，請 AI 協助前處理轉檔（單色或 256 彩色量化）

```text
請依照 docs/08-Pixel-Board-Animation-and-Camera-Spec.md 第 1.4 與第 5 節工作流，使用本機 Python（Pillow）幫我把附加圖片轉成 kw-pixel-v1 JSON：

- 目標尺寸：<例：32×64 偏高直幅 / 64×64 方圖 / 96×32 超寬長卷>
- 色彩模式：<單色（threshold / bayer / floyd） 或 256 彩色量化（取最接近的 4..16 色對應標準 xterm-256 色碼寫入 palette，背景壓成 '.'）>
- 對比度：<建議 1.3–1.8>｜是否反白（僅單色）：<否 / 是>
- triggers：<2–4 個觸發詞>
- 運鏡 camera：<無 / top_down / bottom_up / left_right>

產出 JSON 後，請同時確認輪廓與重點色清楚、清除邊緣 1 格孤點，並驗證符合 kw-pixel-v1 格式（含 palette 與 <= 1 MiB）。
```

### 模板 C：交給 AI 審查／修復既有 JSON 圖包

```text
請對照 docs/08-Pixel-Board-Animation-and-Camera-Spec.md 檢查這份 .kwpixel.json：
1. 驗證是否含未允許欄位、前後空白、重複 triggers、超界尺寸或非遞減 camera.at_ms；
2. 若含 palette：檢查色數 1..64、鍵為單一合法 ASCII 符號（非 '.' 或 '#'）、值為 0..255 整數；不可為空物件 {}；
3. 逐格核對 frames 與 en_variant.frames 每列字串長度 == cols、列數 == rows，且所有字元僅限 '.'、'#' 或該條目 palette 已定義符號；
4. 確認 UTF-8 位元組數 <= 1,048,576；
5. 若有任何錯誤請列出原因並輸出修正後的完整 JSON。
```

