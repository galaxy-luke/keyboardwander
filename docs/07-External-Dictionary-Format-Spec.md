# 外部個人詞庫匯入規範（`kw-dict-v1`）

> **核心定位**：`Keyboard-Wander`（鍵盤漫遊）將「同 App 完整換機備份」與「外部個人詞庫匯入」物理分流：
> - **`.keyboardwanderbak`**：`Argon2id + XChaCha20-Poly1305` 強加密完整備份（含設定、詞頻、個人自造詞、快捷片語、釘選剪貼與信箱歷史）。
> - **`kw-dict-v1`（及相容純文字格式）**：免密碼、純記憶體解析、**匯入後立即以 SQLCipher AES-256 加密落盤**，絕不產生明文暫存檔，亦參與 `McBopomofoLM` 整句自動選字。

---

## 1. 最保守法務與資安邊界

為維持 100% 合法商用、零逆向風險與零惡意檔案風險，App 內建匯入器嚴格遵守以下紅線：
- **僅支援公開純文字格式**（UTF-8 / UTF-16LE / UTF-16BE）。
- **明確拒絕閉源二進位／資料庫檔**：不直接讀取外部 SQLite（`.db` / `.sqlite3`）、超注音舊版 `.czy`、微軟內部 `.UPT`、自然 `.gox` / `.go10`、搜狗 `.scel` / 百度 `.bdict`。請先以各輸入法官方匯出功能轉為純文字 CSV / TXT / JSON 後再匯入。
- **硬性安全上限**：單檔 **≤ 5 MB**、Gboard ZIP 解壓 **≤ 5 MB**（僅串流讀單一 `dictionary.txt`）、單次 **≤ 10,000 筆自造詞 / 500 筆快捷片語**、單行 **≤ 1,024 字元**。
- **XML XXE 防護**：Apple `.plist` 解析器拒絕任何 `<!ENTITY` 宣告。
- **三行程隔離**：所有解析與預覽 UI 僅位於主程式 `:app-settings`（`FLAG_SECURE`），`:ime` 鍵盤本體零解析器、零聯網；密碼框／金融裝甲態下引擎立即停用並隱藏個人自造詞且凍結學習，於鎖屏（BFU）、螢幕關閉、系統記憶體回收（`trimMemory(2)`）或卸載資料庫時以原生 `fk_secure_zero` 卸載並歸零記憶體中的個人自造詞緩衝。

---

## 2. 官方統一標準格式（`kw-dict-v1`）

### 2.1 主力格式：CSV / TSV（UTF-8）

```csv
# kw-dict-v1
type,word,reading,weight,group
phrase,鍵盤漫遊,ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ,100,zh_tw
phrase,台積電,ㄊㄞˊ ㄐㄧ ㄉㄧㄢˋ,50,zh_tw
phrase,人工智慧,,10,zh_tw
shortcut,台北市信義區市府路1號,addr,,all
```

| 欄位 | `phrase`（整句個人自造詞） | `shortcut`（快捷片語） |
| :--- | :--- | :--- |
| `type` | `phrase` | `shortcut` |
| `word` | 詞彙本體（不含空白／控制字元，≤ 32 字元） | 展開後完整片語（≤ 512 字元） |
| `reading` | 台灣注音（以 `-` 或空白分隔；**可留空**，由 App 依內建 MIT 單字表自動補音並在預覽標示） | 觸發快捷碼（≤ 32 字元，不分大小寫） |
| `weight` | 選填，整數 `1..1,000,000`（預設 `100`） | 留空 |
| `group` | 選填，保留欄（預設 `zh_tw`） | `all` / `en` / `zh_tw` / `zh_cn`（預設 `all`） |

### 2.2 結構化格式：JSON（`kw-dict-v1.json`）

```json
{
  "format": "keyboard-wander-dict",
  "version": 1,
  "phrases": [
    { "word": "鍵盤漫遊", "reading": "ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", "weight": 100 }
  ],
  "shortcuts": [
    { "trigger": "addr", "expansion": "台北市信義區市府路1號", "group": "all" }
  ]
}
```

---

## 3. 注音自動正規化規則

匯入時會自動統一各輸入法習慣，對齊底層 `McBopomofo` `data.txt` 規格：
- **音節分隔**：空白、全形空白（`　`）、`␣`、`_`、`-` → 統一轉為 `-`。
- **常見誤植修正**：音節內的漢字「`一`」（`U+4E00`）→ 注音「`ㄧ`」（`U+3127`）。
- **輕聲位置統一**：前置輕聲（如 `˙ㄉㄜ`）→ 自動轉為後置輕聲（`ㄉㄜ˙`）。
- **合法性檢查**：每音節 1–4 字元、1–16 音節，僅接受 `U+3105..U+3129` 及聲調 `{ˊ, ˇ, ˋ, ˙}`（每音節至多 1 個聲調）。非注音（例如拉丁拼音）詞條將安全略過並於預覽顯示統計。

---

## 4. 內建自動偵測支援清單

| 來源輸入法 | 支援的純文字匯出格式 | 對應匯入目的地 |
| :--- | :--- | :--- |
| **Keyboard-Wander 標準** | `kw-dict-v1` CSV / TSV / JSON | 整句自造詞＋快捷片語 |
| **新酷音（新版）** | `user_dict.csv`（`詞,注音,boost`） | 整句自造詞 |
| **自然輸入法** | `.csv`（`詞,詞頻,注音` 或純詞彙表） | 整句自造詞（缺注音自動補音） |
| **小麥注音** | `data.txt` / `phrase-user.txt`（`注音 詞 分數`） | 整句自造詞 |
| **微軟新注音** | 匯出片語 `.txt`（UTF-8 / UTF-16） | 整句自造詞 |
| **Rime** | `*.dict.yaml` / `*.userdb.txt`（注音條目） | 整句自造詞（自動略過拼音條目） |
| **Google Gboard** | `PersonalDictionary.zip` / `dictionary.txt` | 有捷徑 → 快捷片語；無捷徑純中文 → 整句自造詞 |
| **Apple 系統替代文字** | `Text Substitutions.plist`（XML，停用 XXE） | 快捷片語 |

*(註：所有外部匯入之自造詞皆標記 `source = 'external'`，可在設定頁選擇「合併匯入」、「覆蓋舊外部詞」或「清除外部匯入詞」，不影響手動詞彙、快捷片語與日常學習詞頻。)*

---

## 5. Python 快速轉出 `kw-dict-v1.csv` 範本

若使用者手邊已有其他工具匯出的純文字清單，可用 10 行標準 Python 轉為標準格式（免第三方套件）：

```python
import csv

rows = [
    ("phrase", "鍵盤漫遊", "ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", 100, "zh_tw"),
    ("shortcut", "台北市信義區市府路1號", "addr", "", "all"),
]

with open("my_dict_kw_v1.csv", "w", encoding="utf-8", newline="") as f:
    f.write("# kw-dict-v1\n")
    w = csv.writer(f)
    w.writerow(["type", "word", "reading", "weight", "group"])
    w.writerows(rows)
```
