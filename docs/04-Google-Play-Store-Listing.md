# Google Play 上架資料包 — 鍵盤漫遊（Keyboard-Wander）

> **套件識別碼（上架後永久鎖定）**：`com.keyboardwander.ime`
> **目標平台**：Android 9+（`minSdk = 28`, `targetSdk = 35`, 100% 16 KB ELF 頁面對齊）

---

## 1. 商店基本資訊（Store Listing）

### 繁體中文（台灣 `zh-TW`）
- **應用程式名稱（30 字內）**：`鍵盤漫遊 Keyboard-Wander — 離線輸入法`
- **簡短說明（80 字內）**：
  > 100% 離線防竊資注音／拼音／語音／手寫輸入法：鍵盤實體零聯網、零廣告、抗量子雙簽章驗證與本地 AES-256 加密。
- **完整說明（4,000 字內）**：
  > **鍵盤漫遊（Keyboard-Wander）** 是一款為隱私與極致手感而生的純原生 Android 輸入法。我們堅持鍵盤打字本體 **物理零網路連線、零廣告、零帳號、零訂閱陷阱**——你的每一次打字、語音與個人字典，100% 留在你自己的手機裡。
  >
  > **【全能中文與雙語輸入體驗】**
  > • **多元注音配置**：標準大千 41 鍵（支援首碼聲母簡拼快打，如 `ㄋㄕㄅㄕ` → 你是不是）、倚天 26 鍵、許氏 26 鍵、3×4 九宮格。
  > • **完整拼音與五筆畫**：全拼音、4 種主流雙拼（小鶴／自然碼／微軟／國標）、11 組模糊音自由勾選，以及 2.9 萬字五筆畫輸入。
  > • **中英離線滑行輸入**：支援英文 QWERTY 與注音（大千／倚天 26／許氏 26）滑行連打，三段靈敏度可調。
  > • **兩岸詞彙繁簡互轉**：工具列一鍵 `[繁 / 簡]`，內建 OpenCC 兩岸慣用詞轉換（軟體 ↔ 软件）。
  > • **高效率神級手勢**：空白鍵左右滑移游標、退格鍵左滑整詞刪除、8 向十字盲撥快捷盤、SwiftKey 風格鍵盤現場拖拉調高度、長輩友善無段大字體與 22 套精選深淺主題。
  >
  > **【資料安全第一性原則：預設 100% 離線語音，亦可自主開啟 Google 系統語音】**
  > • **完全離線語音包（預設原則）**：支援 MIT Whisper-base（高精準標點）、Apache-2.0 Zipformer-small（極速即時跳字）與兩段式混合模式，搭配 Silero VAD 降噪，辨識完畢原生記憶體立即歸零，飛航模式也能用。
  > • **自主選用 Google 系統線上語音**：若您不想下載模型或需要系統雲端詞庫，亦可依需求於設定自主開啟「系統／Google 語音服務」；App 本體與鍵盤維持資料安全第一性原則，連線服務僅限於您自主開啟該功能時由 Google 系統語音服務處理。
  > • **全螢幕離線草書手寫**：連筆草書辨識，並為生僻字自動標註注音讀音。
  > • **離線雙語即時翻譯**：邊打中文邊即時翻成外語，飛航模式同樣可用。
  >
  > **【銀行金庫級 ＋ 抗量子安全防護】**
  > • **鍵盤本體物理零聯網**：輸入法獨立行程（`:ime`）完全不含網路庫、廣告 SDK 或追蹤碼，並支援開機鎖屏解鎖前（Direct Boot）唯讀保護。
  > • **金融／密碼框自動裝甲**：進入密碼框、銀行、行動支付、加密錢包與密碼管家 App 自動凍結學詞與剪貼紀錄。
  > • **AES-256 本地加密個人字典 ＆ 零帳號換機備份**：使用 SQLCipher + 硬體 KeyStore（StrongBox / TEE）加密；匯出 `.keyboardwanderbak` 採 Argon2id + XChaCha20-Poly1305 端對端加密。
  > • **認證來源 ＋ 抗量子雙簽章核驗**：離線套件皆經 512-bit BLAKE3 / SHA-512 完整性雜湊與 Ed25519 ＋ NIST FIPS 204 ML-DSA-65 抗量子雙簽章驗證。

### English (`en-US`)
- **App Name**: `Keyboard-Wander`
- **Short Description**:
  > 100% offline privacy keyboard: Zhuyin, Pinyin, Glide, Offline Voice & Handwriting with zero keyboard networking, zero ads, and AES-256 local encryption.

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
& "C:\Users\Luke\AppData\Local\Programs\gradle-8.10.2\bin\gradle.bat" :app:bundleRelease :app:verifyReleaseIsolation
```
