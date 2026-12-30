# Google Play 上架資料包 — 鍵盤漫遊（Keyboard-Wander）

> **套件識別碼（上架後永久鎖定）**：`com.keyboardwander.ime`
> **目標平台**：Android 9+（`minSdk = 28`, `targetSdk = 37`, 100% 16 KB ELF 頁面對齊）

---

## 1. 商店基本資訊（Store Listing）

### 繁體中文（台灣 `zh-TW`）
- **應用程式名稱（30 字內）**：`鍵盤漫遊 Keyboard-Wander 隱私輸入法`
- **簡短說明（80 字內）**：
  > 預設離線的隱私注音／拼音輸入法：鍵盤本體零聯網零廣告、AES-256 本地加密字典，支援離線語音手寫與選配系統語音。
- **完整說明（4,000 字內）**：
  > **鍵盤漫遊（Keyboard-Wander）** 是一款為隱私與極致手感而生的純原生 Android 輸入法（**預設離線優先 Offline-First**）。鍵盤打字進程本體 **物理零網路連線、零廣告、零帳號、零訂閱陷阱**——你的每一次按鍵打字與個人字典，全部加密留在手機本地。
  >
  > **【全能中文與雙語輸入體驗】**
  > • **多元注音配置**：標準大千 41 鍵（支援首碼聲母簡拼快打，如 `ㄋㄕㄅㄕ` → 你是不是）、倚天 26 鍵、許氏 26 鍵、3×4 九宮格。
  > • **智慧容錯與台灣語境選字**：支援聲韻母按反容錯、長句分段改詞、數字量詞語境選字（`216 巷`／`共 3 項`／`第 2 版`）、每 App `均 / 聊 / 書` 風格切換、8 方向比重邊界感應與英文 2D 鄰鍵精準備援。
  > • **完整拼音與五筆畫**：全拼音、4 種主流雙拼（小鶴／自然碼／微軟／國標）、11 組模糊音自由勾選，以及 2.9 萬字五筆畫輸入。
  > • **中英離線滑行輸入**：支援英文 QWERTY 與注音（大千／倚天 26／許氏 26）滑行連打，三段靈敏度可調。
  > • **兩岸詞彙繁簡互轉**：工具列一鍵 `[繁 / 簡]`，內建 OpenCC 兩岸慣用詞轉換（軟體 ↔ 软件）。
  > • **高效率神級手勢**：空白鍵左右滑移游標、退格鍵左滑整詞刪除、8 向十字盲撥快捷盤、SwiftKey 風格鍵盤現場拖拉調高度、無段大字體與 22 套精選深淺主題（WCAG AA 對比）。
  >
  > **【資料安全第一性原則：預設雙款離線語音，亦可自主開啟 Google 系統語音】**
  > • **完全離線雙款單引擎語音包（預設原則）**：可選下載 Apache-2.0 **X-ASR 中英主力**（~168 MB，極速中英混說＋自動標點與大小寫、零幻覺）與 **Qwen3-ASR 旗艦多語**（~941 MB，中英混說＋多語／台語／粵語，建議 12 GB+ RAM），搭配 OpenCC 自動轉台灣繁體、10 組收音膠囊配色、口語標點與 Silero VAD 降噪；辨識完畢原生記憶體立即歸零，飛航模式也能用。
  > • **自主選用 Google 系統線上語音**：若您不想下載模型或需要系統雲端詞庫，亦可依需求於設定自主開啟「系統／Google 語音服務」；僅於您主動啟用該模式時才會由 Android 系統語音服務連線辨識，其餘時候保持離線。
  > • **全螢幕離線草書手寫 ＆ 即時雙語翻譯**：選配下載模型後飛航模式即可使用，生僻字手寫自動標註注音讀音。
  >
  > **【銀行金庫級 ＋ 個人自造詞庫與外部純文字字典匯入】**
  > • **鍵盤本體物理零聯網**：輸入法獨立行程（`:ime`）完全不含網路庫、廣告 SDK、內購 SDK 或追蹤碼，並支援開機鎖屏解鎖前（Direct Boot）唯讀保護；僅主設定頁在您手動下載模型或自願一次性打賞（Google Play 結帳）時才使用網路。
  > • **個人自造詞庫（上限 10,000 筆）**：直接參與注音整句自動選字，支援手動新增（留空自動補注音）、長按候選詞單筆忘記學習權重，以及純資料 `.fkdict` 宣告式擴充詞包與一鍵回滾。
  > • **純文字外部字典自動偵測匯入（`kw-dict-v1`）**：免密碼支援 `kw-dict-v1` CSV/TSV/JSON、新酷音、自然、小麥、微軟 TXT、Rime、Gboard ZIP 與 Apple plist；僅於記憶體解析公開純文字（絕不讀取外部 SQLite 或閉源二進位檔），匯入後立即以 SQLCipher AES-256 加密落盤。
  > • **金融／密碼框自動裝甲**：進入密碼框、銀行、行動支付、加密錢包與密碼管家 App 自動凍結學詞、隱藏個人自造詞與剪貼紀錄。
  > • **AES-256 本地加密個人字典 ＆ 零帳號換機備份**：使用 SQLCipher + 硬體 KeyStore（StrongBox / TEE）加密；匯出 `.keyboardwanderbak` 採 Argon2id + XChaCha20-Poly1305 端對端加密（含個人自造詞）。
  > • **認證來源 ＋ 抗量子雙簽章核驗**：離線套件皆經 512-bit BLAKE3 / SHA-512 完整性雜湊與 Ed25519 ＋ NIST FIPS 204 ML-DSA-65 抗量子雙簽章驗證。

### 本次版本更新日誌（What's New — `v1.5.78 / versionCode 157`）

**繁體中文（`zh-TW`，500 字內）**：
> • 新增「多國語言鍵盤（9 國亞洲語系）」選配：支援日文羅馬字、韓文 2-Set、越南文 Telex、泰文 Kedmanee、印尼／馬來、菲律賓、緬甸 Unicode（非 Zawgyi）、高棉 NiDA 與寮文（預設 0 勾選，對中英打字零影響；勾選後短按 [中/En] 輪換、長按快速直選）。
> • 日文支援選配下載 Google Mozc 離線漢字詞庫（BSD-3-Clause，約 3.5 MB），通過 Ed25519 + NIST ML-DSA-65 抗量子雙簽與 SHA-512 + BLAKE3-512 雙雜湊核驗，零聯網唯讀掛載。
> • 內建安全點陣小彩蛋新增 9 國亞洲語言關鍵字（維持獨立 25% 機率與播完停 1 秒收合）。
> • 完成併發安全、UTF-8 邊界校驗與多語生命週期硬化。

**English (`en-US`, 500 chars max)**:
> • New opt-in 9-language Asian keyboard module (Japanese Romaji, Korean 2-Set, Vietnamese Telex, Thai Kedmanee, Indonesian/Malay, Filipino, Myanmar Unicode, Khmer NiDA, Lao). Off by default with zero impact on Chinese/English typing; short-press [中/En] cycles and long-press opens the quick picker.
> • Optional BSD-3-Clause Google Mozc offline Japanese Kanji pack (~3.5 MB) with Ed25519 + ML-DSA-65 and SHA-512 + BLAKE3-512 verification.
> • Built-in safe pixel animations now support 9-language keywords.
> • Hardened concurrency, mmap UTF-8 validation, and lifecycle safety.

### English (`en-US`)
- **App Name**: `Keyboard-Wander`
- **Short Description**:
  > Offline-first privacy keyboard: Zhuyin, Pinyin, Glide, Voice & local AES-256.

---

## 2. 官網與商店必備網址（`keyboardwander.kiliancraft.com`）

| Google Play Console 欄位 | 填寫內容 |
| :--- | :--- |
| **網站（Website）** | `https://keyboardwander.kiliancraft.com` |
| **隱私權政策（Privacy Policy）** | `https://keyboardwander.kiliancraft.com/privacy` |
| **支援電子郵件（Support Email）** | `keyboardwander@kiliancraft.com` |
| **支援網站（Support URL）** | `https://keyboardwander.kiliancraft.com/#contact` |
| **應用程式類別** | 工具（Tools） |
| **內容分級** | 普遍級（Everyone / IARC 3+） |

---

## 3. Google Play 資料安全性表單（Data Safety）填答指南

1. **您的應用程式是否會收集或分享任何必要的使用者資料類型？**
   - 依含 **Google Play Billing（自願一次性贊助）** 之版本，請選 **「是（Yes）」**，並僅勾選以下 1 項（供 Google Play 處理自願贊助付款）：
     - **財務資訊（Financial info）→ 購買記錄（Purchase history）**：
       - **已收集（Collected）**＋ **僅為支援 App 功能／用戶主動發起之交易（Optional — 僅限使用者主動點擊贊助結帳時由 Google Play 結帳系統處理，不影響所有免費輸入法功能）**；傳輸加密（HTTPS），資料為自願觸發且不可供追蹤。
   - **其餘全部類別（位置、個人識別資訊、打字內容、訊息、音訊、聯絡人、裝置 ID）皆為「否（Not collected / Not shared）」**：
     - 鍵盤進程 `:ime` 物理無網路權限、無遙測、無廣告 SDK、無帳號系統。
     - 個人字典、學習詞頻、釘選剪貼簿全部以 AES-256 加密儲存於裝置本機，絕不上傳任何伺服器。
     - 離線語音與手寫模型僅於使用者手動點擊時透過 HTTPS 從認證來源下載；系統／Google 線上語音辨識預設關閉。
2. **是否支援帳號刪除？** → 本 App **無帳號系統**（不需建立或登入帳號）。

---

## 4. Play Console「自願一次性贊助」3 個內購商品設定（上架後啟用）

上傳已含 Play Billing 的 `app-release.aab` 至封閉／內部測試軌後，前往 **透過 Play 營利 → 商品 → 一次性商品（One-time products）** 建立以下 3 個完全同名 ID（並設為 **啟用 / Active**）：

| 商品 ID（Product ID） | 商品名稱 | 建議售價（台灣 TWD） | 備註 |
| :--- | :--- | :---: | :--- |
| `keyboardwander_tip_coffee` | 小杯美式（一次性贊助） | NT\$ 50 | 消耗型，自動核銷可重複打賞 |
| `keyboardwander_tip_boba` | 台灣珍奶（一次性贊助） | NT\$ 120 | 消耗型，自動核銷可重複打賞 |
| `keyboardwander_tip_armor` | 頂級護航（一次性贊助） | NT\$ 300 | 消耗型，自動核銷可重複打賞 |

---

## 5. 正式簽章 Keystore 產生與更新打包指令（已建置於本機）

```powershell
# 1. 建立正式 Release Upload Keystore（妥善備份 .jks 檔案與密碼，絕勿加入 Git！）
keytool -genkeypair -v `
  -keystore "C:\Users\Luke\Documents\KeyboardWander-Release\keyboardwander-upload.jks" `
  -alias keyboardwander_upload `
  -keyalg RSA -keysize 4096 -validity 10000

# 2. 在 android-app/local.properties 加入（此檔已在 .gitignore）：
# KEYBOARDWANDER 簽章變數：
# KEYBOARDWANDER_KEYSTORE_PATH=C:/Users/Luke/Documents/KeyboardWander-Release/keyboardwander-upload.jks
# KEYBOARDWANDER_KEYSTORE_PASSWORD=<你的Keystore密碼>
# KEYBOARDWANDER_KEY_ALIAS=keyboardwander_upload
# KEYBOARDWANDER_KEY_PASSWORD=<你的Key密碼>

# 3. 產出已簽章 Google Play 上架檔 app-release.aab 並執行 Gate 4 完整驗證：
$env:JAVA_HOME = "C:\Users\Luke\AppData\Local\Programs\Temurin-17\jdk-17.0.21.1+2"
$env:ANDROID_SDK_ROOT = "C:\Users\Luke\AppData\Local\Android\Sdk"
Set-Location "d:\My_Projects\FongKey\android-app"
& "C:\Users\Luke\AppData\Local\Programs\gradle-9.6.0\bin\gradle.bat" :app:bundleRelease :app:verifyReleaseIsolation
```
