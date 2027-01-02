# Google Play 上架資料包 — 鍵盤漫遊（Keyboard-Wander）

> **套件識別碼（上架後永久鎖定）**：`com.keyboardwander.ime`
> **目標平台**：Android 9+（`minSdk = 28`, `targetSdk = 37`, 100% 16 KB ELF 頁面對齊）
> **命名原則**：台灣（`zh-TW`）標題保留「**注音輸入法**」，其餘 18 國語系與自訂商店頁標題僅使用當地「**輸入法 / Keyboard**」名稱；注音／拼音／五筆畫／多國鍵盤等關鍵字統一置入簡短說明、完整說明與 Google Play 商店標籤。

---

## 1. 多國商店基本資訊（19 語系 Store Listings ＋ 2 組國家自訂商店頁）

### 1.0 19 語系總覽與素材對應表

| Google Play 語系 | 應用程式名稱（≤ 30 字元） | 字數 | 商店圖包路徑 |
| :--- | :--- | :---: | :--- |
| **`zh-TW`（繁體中文・台灣）** | `鍵盤漫遊 Keyboard-Wander 注音輸入法` | 26 | `store-assets/i18n/zh-tw/` |
| **`zh-CN`（简体中文）** | `键盘漫游 Keyboard-Wander 输入法` | 24 | `store-assets/i18n/zh-cn/` |
| **`en-US`（English）** | `Keyboard-Wander Keyboard` | 24 | `store-assets/i18n/en/` |
| **`ja-JP`（日本語）** | `Keyboard-Wander キーボード` | 21 | `store-assets/i18n/ja/` |
| **`ko-KR`（한국어）** | `Keyboard-Wander 키보드` | 19 | `store-assets/i18n/ko/` |
| **`vi`（Tiếng Việt）** | `Keyboard-Wander Bàn phím` | 24 | `store-assets/i18n/vi/` |
| **`th`（ไทย）** | `Keyboard-Wander คีย์บอร์ด` | 25 | `store-assets/i18n/th/` |
| **`de-DE`（Deutsch）** | `Keyboard-Wander Tastatur` | 24 | `store-assets/i18n/de/` |
| **`fr-FR`（Français）** | `Keyboard-Wander Clavier` | 23 | `store-assets/i18n/fr/` |
| **`es-ES`（Español）** | `Keyboard-Wander Teclado` | 23 | `store-assets/i18n/es/` |
| **`pt-BR`（Português）** | `Keyboard-Wander Teclado` | 23 | `store-assets/i18n/pt/` |
| **`it-IT`（Italiano）** | `Keyboard-Wander Tastiera` | 24 | `store-assets/i18n/it/` |
| **`ru-RU`（Русский）** | `Keyboard-Wander Клавиатура` | 26 | `store-assets/i18n/ru/` |
| **`id`（Bahasa Indonesia）** | `Keyboard-Wander Papan Ketik` | 27 | `store-assets/i18n/id/` |
| **`ms`（Bahasa Melayu）** | `Keyboard-Wander Papan Kekunci` | 29 | `store-assets/i18n/ms/` |
| **`fil`（Filipino）** | `Keyboard-Wander Keyboard` | 24 | `store-assets/i18n/fil/` |
| **`my-MM`（မြန်မာ）** | `Keyboard-Wander ကီးဘုတ်` | 23 | `store-assets/i18n/my/` |
| **`km-KH`（ខ្មែរ）** | `Keyboard-Wander ក្តារចុច` | 24 | `store-assets/i18n/km/` |
| **`lo-LA`（ລາວ）** | `Keyboard-Wander ແປ້ນພິມ` | 23 | `store-assets/i18n/lo/` |

**建議 Google Play 商店標籤（Play Console 最多勾選 5 個預設標籤）**：
- `工具（Tools）`、`生產力（Productivity）`、`個人化（Personalization）`、`語言（Languages）`、`安全性（Security）`（實際選項名稱依 Play Console 當下預設清單為準）。
- **ASO 關鍵字佈局**：於簡短說明／完整說明自然涵蓋「注音輸入法、拼音、雙拼、五筆畫、離線輸入法、隱私鍵盤、日文 12 鍵 Flick、韓文天地人／兩套式、越南文 Telex／VNI、泰文 Kedmanee、德文 QWERTZ、法文 AZERTY、西／葡／義／俄 ЙЦУКЕН、印／馬／菲／緬 Unicode／高棉 NiDA／寮文、手寫反查、離線語音、AES-256」。

> 每個 `store-assets/i18n/<slug>/`（共 19 組）與 `store-assets/custom/<slug>/`（共 2 組自訂商店頁）皆包含 `play-feature-graphic-1024x500.png`（`1024×500`）與 `01`–`07` 共 7 張 `1080×1920` 手機截圖；`zh-tw` 同步鏡像至 `store-assets/` 根目錄與 `web-site/screenshots/`，其餘 18 國核心語系截圖同步鏡像至 `web-site/screenshots/<slug>/`（`custom/` 僅供 Play Console 自訂商店頁上傳，不鏡像至官網）。

---

### 1.1 繁體中文（台灣 `zh-TW`）
- **應用程式名稱（30 字內）**：`鍵盤漫遊 Keyboard-Wander 注音輸入法`
- **簡短說明（80 字內）**：
  > 預設離線隱私注音輸入法：鍵盤零聯網零廣告、AES-256 加密字典，支援離線語音手寫與 15 國亞歐鍵盤。
- **完整說明（4,000 字內）**：
  > **鍵盤漫遊（Keyboard-Wander）** 是一款為隱私與極致手感而生的純原生 Android 輸入法（**預設離線優先 Offline-First**）。鍵盤打字進程本體 **物理零網路連線、零廣告、零帳號、零訂閱陷阱**——你的每一次按鍵打字與個人字典，全部加密留在手機本地。
  >
  > **【全能注音、拼音與 15 國亞歐離線鍵盤】**
  > • **多元注音配置**：標準大千 41 鍵（支援首碼聲母簡拼快打，如 `ㄋㄕㄅㄕ` → 你是不是）、倚天 26 鍵、許氏 26 鍵、3×4 九宮格。
  > • **智慧容錯與台灣語境選字**：支援聲韻母按反容錯、長句分段改詞、數字量詞語境選字（`216 巷`／`共 3 項`／`第 2 版`）、每 App `均 / 聊 / 書` 風格切換、8 方向比重邊界感應與英文 2D 鄰鍵精準備援。
  > • **完整拼音與五筆畫**：全拼音、4 種主流雙拼（小鶴／自然碼／微軟／國標）、11 組模糊音自由勾選，以及 2.9 萬字五筆畫輸入。
  > • **15 國亞歐離線鍵盤（18 種版面，預設全關）**：亞洲 9 國（日文 12 鍵五十音 Flick＋Mozc 漢字轉換、韓文 2-Set 上滑雙子音＋天地人 10 鍵、越南文 Telex 英文還原＋VNI、泰文 Kedmanee、印／馬／菲／緬／高棉／寮智慧音節重排）與歐洲 6 國（西／法 AZERTY／德 QWERTZ／葡／義／俄）；App 介面支援 19 種語言。
  > • **中英離線滑行輸入**：支援英文 QWERTY 與注音（大千／倚天 26／許氏 26）滑行連打，三段靈敏度可調。
  > • **兩岸詞彙繁簡互轉**：工具列一鍵 `[繁 / 簡]`，內建 OpenCC 兩岸慣用詞轉換（軟體 ↔ 软件）；啟用第 3 語系後左下切換鍵動態顯示「目前/下一個」並支援長按滑選最多 5 語快選膠囊。
  > • **高效率手勢與 26 套主題**：空白鍵左右滑移游標、退格鍵左滑整詞刪除、8 向十字盲撥快捷盤、現場拖拉調高度、無段大字體與 26 套精選深淺主題（WCAG AA 對比）。
  >
  > **【資料安全第一性原則：預設雙款離線語音，亦可自主開啟 Google 系統語音】**
  > • **完全離線雙款單引擎語音包（預設原則）**：可選下載 Apache-2.0 **X-ASR 中英主力**（~168 MB，極速中英混說＋自動標點與大小寫、零幻覺）與 **Qwen3-ASR 旗艦多語**（~941 MB，中英混說＋多語／台語／粵語，建議 12 GB+ RAM），搭配 OpenCC 自動轉台灣繁體、10 組收音膠囊配色、口語標點與 Silero VAD 降噪；辨識完畢原生記憶體立即歸零，飛航模式也能用。
  > • **自主選用 Google 系統線上語音**：若不想下載模型或需要系統雲端詞庫，亦可於設定自主開啟「系統／Google 語音服務」；僅於主動啟用時由 Android 系統語音服務連線辨識，其餘時候保持離線。
  > • **全螢幕離線草書手寫 ＆ 即時雙語翻譯**：選配下載模型後飛航模式即可使用，生僻字手寫自動標註注音讀音。
  >
  > **【銀行金庫級加密 ＆ 個人自造詞庫與純文字外部字典匯入】**
  > • **鍵盤本體物理零聯網**：輸入法獨立行程（`:ime`）完全不含網路庫、廣告 SDK、內購 SDK 或追蹤碼，並支援開機鎖屏解鎖前（Direct Boot）唯讀保護；僅主設定頁在手動下載模型或自願一次性打賞（Google Play 結帳）時才使用網路。
  > • **個人自造詞庫（上限 10,000 筆）**：直接參與注音整句自動選字，支援手動新增（留空自動補注音）、長按候選詞單筆忘記學習權重，以及純資料 `.fkdict` 宣告式擴充詞包與一鍵回滾。
  > • **純文字外部字典自動偵測匯入（`kw-dict-v1`）**：免密碼支援 `kw-dict-v1` CSV/TSV/JSON、新酷音、自然、小麥、微軟 TXT、Rime、Gboard ZIP 與 Apple plist；僅於記憶體解析公開純文字，匯入後立即以 SQLCipher AES-256 加密落盤。
  > • **金融／密碼框自動裝甲**：進入密碼框、銀行、行動支付、加密錢包與密碼管家 App 自動凍結學詞、隱藏個人自造詞與剪貼紀錄。
  > • **AES-256 本地加密 ＆ 零帳號換機備份**：使用 SQLCipher + 硬體 KeyStore（StrongBox / TEE）加密；匯出 `.keyboardwanderbak` 採 Argon2id + XChaCha20-Poly1305 端對端加密。
  > • **抗量子雙簽章核驗**：離線套件皆經 512-bit BLAKE3 / SHA-512 雜湊與 Ed25519 ＋ NIST FIPS 204 ML-DSA-65 抗量子雙簽章驗證。
- **What's New（`v1.5.89`，500 字內）**：
  > • 新增選配 TinyASR 輕量離線多語語音引擎（Apache-2.0，零 R2 儲存）：提供 12 個按需語言包（單包約 29–38 MB），涵蓋 18 國語言與粵語（含日韓越泰寮印馬緬高棉與歐語）。
  > • 不動既有 X-ASR／Qwen3-ASR 與 Google 系統語音預設體驗，採單槽記憶體互斥防雙倍 RAM 佔用。
  > • 直載鎖定 HuggingFace 快照，經精確大小、SHA-512 與 BLAKE3-512 雙雜湊驗證與有界解壓，並強化原生音訊緩衝即時清零與下載器互斥保護。

---

### 1.2 简体中文（`zh-CN`）
- **应用名称（30 字内）**：`键盘漫游 Keyboard-Wander 输入法`
- **简短说明（80 字内）**：
  > 默认离线隐私输入法：键盘零联网零广告、AES-256 加密词典，支持拼音双拼五笔画、离线语音手写与 15 国键盘。
- **完整说明（4,000 字内）**：
  > **键盘漫游（Keyboard-Wander）** 是一款为隐私与手感打造的纯原生 Android 输入法（**默认离线优先**）。键盘进程（`:ime`）**物理零联网、零广告、零账号、零订阅陷阱**——每一次按键与个人词典都加密保存在设备本地。
  >
  > **【全能中文与 15 国亚欧离线键盘】**
  > • **拼音、双拼与五笔画**：支持全拼、4 种主流双拼（小鹤／自然码／微软／国标）、11 组模糊音、2.9 万字五笔画及两岸繁简词库一键互转（OpenCC）。
  > • **注音与多元布局**：同时内置台湾标准大千、倚天 26、许氏 26 与九宫格注音，以及英文 2D 邻键纠错与滑行输入。
  > • **15 国亚欧离线键盘（18 种布局，默认全关）**：日语 12 键五十音滑选与 Mozc 汉字转换、韩语两套式与天地人 10 键、越南语 Telex/VNI（英文自动还原）、泰／印尼／马来／菲律宾／缅甸／高棉／老挝智能音节重排，以及西／法 AZERTY／德 QWERTZ／葡／意／俄原生键盘；界面支持 19 种语言。
  > • **效率手势与 26 套主题**：空格滑移光标、退格整词删除、8 向十字快捷盘、现场拖动调高度与 26 套 WCAG 高对比浅深主题。
  >
  > **【默认双款离线语音 · 可自主选用系统语音】**
  > • **离线语音模型（Apache-2.0）**：可选下载 **X-ASR 中英主力**（~168 MB，自动标点与大小写）与 **Qwen3-ASR 旗舰多语**（~941 MB，多语与方言），配合 Silero VAD 降噪与 11 条动态收音波纹，飞行模式也能转写。
  > • **全屏离线手写与即时双语翻译**：手写自动置顶不挡手，生僻字实时标注读音。
  > • **自主选用 Google 系统语音**：仅在您主动开启时由系统语音服务联网识别。
  >
  > **【银行级本地加密与抗量子双签名】**
  > • **SQLCipher AES-256 个人词典**：支持上限 10,000 条自造词与纯文本外部词库导入（`kw-dict-v1` CSV/TSV/JSON、Rime、Gboard ZIP、Apple plist），硬件 StrongBox / TEE 密钥保护。
  > • **零账号加密备份**：导出 `.keyboardwanderbak` 采用 Argon2id + XChaCha20-Poly1305 端到端加密。
  > • **密码／银行自动装甲与抗量子校验**：输入密码与支付应用自动冻结学习；离线包经 BLAKE3-512 / SHA-512 与 Ed25519 + NIST FIPS 204 ML-DSA-65 双重验签。
- **What's New（`v1.5.89`，500 字内）**：
  > • 新增可选 TinyASR 轻量离线多语语音引擎（Apache-2.0，零 R2 存储）：提供 12 个按需语言包（单包约 29–38 MB），覆盖 18 种语言与粤语。
  > • 不影响现有 X-ASR／Qwen3-ASR 与 Google 系统语音默认体验，采用单槽内存互斥避免双倍 RAM 占用。
  > • 直链锁定 HuggingFace 快照，经精确大小、SHA-512 与 BLAKE3-512 双哈希校验及有界解压，并加强原生音频缓冲即时清零与下载器互斥保护。

---

### 1.3 English (`en-US`)
- **App Name (<= 30 chars)**: `Keyboard-Wander Keyboard`
- **Short Description (<= 80 chars)**:
  > Offline-first privacy keyboard: 15 languages, voice, handwriting & AES-256.
- **Full Description (<= 4,000 chars)**:
  > **Keyboard-Wander** is a pure native Android keyboard built around **offline-first privacy and zero telemetry**. The typing process (`:ime`) is **physically air-gapped — zero network libraries, zero ads, zero accounts, and zero subscriptions**. Every keystroke and personal word stays encrypted on your device.
  >
  > **【15 Asian & European Offline Keyboards (18 Layouts)】**
  > • **Opt-in Multilingual Catalog**: Japanese (12-key 50-on Flick + Romaji + Mozc multi-segment Kanji), Korean (2-Set with swipe-up double consonants + Cheonjiin 10-key), Vietnamese (Telex with English auto-restore + VNI), Thai (Kedmanee), Indonesian, Malay, Filipino, Myanmar (Unicode smart reordering), Khmer (NiDA), Lao, Spanish, French (AZERTY), German (QWERTZ), Portuguese, Italian, and Russian (ЙЦУКЕН).
  > • **Chinese & Bilingual Power Tools**: Full Taiwanese Zhuyin (Daqian, Eten 26, Hsu 26, T9), Full Pinyin, 4 Double Pinyin schemes, Wubi/Stroke input, OpenCC Trad/Simp conversion, and offline English/Zhuyin glide typing.
  > • **Dynamic Quick Switcher**: Separate Trad/Simp entries and a hold-and-slide 5-language quick capsule once a 3rd language is enabled; App UI supports 19 languages.
  > • **26 Accessible Themes & Gestures**: Live drag resizing, bottom anti-mistouch lift, spacebar cursor swipe, backspace word delete, 8-way `[123]` quick flick cross, and 26 WCAG high-contrast light/dark themes.
  >
  > **【On-Device Dual Voice & Handwriting (Optional System Voice)】**
  > • **Offline Voice Engines (Apache-2.0)**: Download **X-ASR** (~168 MB, fast ZH/EN with punctuation) or **Qwen3-ASR** (~941 MB, multilingual/dialects) with Silero VAD and an 11-bar live waveform. Audio stays strictly on-device and clears from memory after decoding.
  > • **Fullscreen Handwriting & Offline Translate**: Floating ink canvas with rare-character pronunciation lookup and on-device bilingual translation in airplane mode.
  > • **Optional Google System Voice**: Off by default; only connects when you explicitly switch to it.
  >
  > **【Vault-Grade Encryption & Post-Quantum Verification】**
  > • **Air-Gapped `:ime` Process**: Verified at build time with Direct Boot (`BFU`) read-only safety before first unlock.
  > • **SQLCipher AES-256 Dictionary**: Up to 10,000 custom words plus plaintext `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, and Apple plist import. Backups export as `.keyboardwanderbak` (Argon2id + XChaCha20-Poly1305).
  > • **Auto-Armor & Post-Quantum Signatures**: Freezes learning on password, banking, wallet, and password-manager apps. Downloadable packs verify BLAKE3-512 / SHA-512 plus hybrid **Ed25519 + NIST FIPS 204 ML-DSA-65** signatures.
- **What's New (`v1.5.89`, <= 500 chars)**:
  > • Added optional TinyASR lightweight offline multilingual voice engine (Apache-2.0, zero R2): 12 on-demand packs (~29–38 MB each) covering 18 languages plus Cantonese.
  > • Existing X-ASR, Qwen3-ASR, and Google system speech defaults stay untouched with strict single-slot RAM exclusivity.
  > • Pinned HuggingFace snapshots verified by exact size, SHA-512, and BLAKE3-512 with bounded decompression, stronger PCM buffer zeroing, and download mutual exclusion.

---

### 1.4 日本語（`ja-JP`）
- **アプリ名（30 文字以内）**：`Keyboard-Wander キーボード`
- **簡単な説明（80 文字以内）**：
  > 物理オフライン＆広告0のプライバシーキーボード。12キーフリック・15言語・音声・手書き・AES-256暗号化。
- **詳しい説明（4,000 文字以内）**：
  > **Keyboard-Wander** は、徹底したプライバシー保護と快適な操作感を両立したネイティブ Android キーボードです。入力プロセス本体（`:ime`）は**物理的に通信ゼロ・広告ゼロ・アカウント不要・サブスクなし**。入力履歴や個人辞書はすべて端末内で暗号化保存されます。
  >
  > **【アジア・欧州 15言語（18配列）のオフラインキーボード】**
  > • **日本語入力**：片手で快適な **12キー50音フリック** とローマ字入力、**Mozc**（BSD-3-Clause）辞書を使った多文節DP漢字変換に対応。
  > • **世界15言語・18配列（すべて初期OFF）**：韓国語（2-Set・天地人10キー）、ベトナム語（Telex英語自動復元・VNI）、タイ語（Kedmanee）、インドネシア語、マレー語、フィリピン語、ミャンマー語、クメール語、ラオ語、スペイン語、フランス語（AZERTY）、ドイツ語（QWERTZ）、ポルトガル語、イタリア語、ロシア語（ЙЦУКЕН）。中国語（注音・拼音・双拼・五筆画・OpenCC繁簡変換）も完全内蔵。
  > • **クイック切替＆19言語UI**：3つ目の言語を有効化すると左下に「現在/次」を表示し、長押しスライドで最大5言語を瞬時に切替。アプリUIも19言語に対応。
  > • **26種のテーマと片手ジェスチャー**：実画面ドラッグで高さ・下部余白・幅を調整。空白スワイプ移動、8方向 `[123]` クイッククロス、26種の WCAG 高コントラストテーマを搭載。
  >
  > **【端末内デュアル音声・全画面手書き・オフライン翻訳】**
  > • **オフライン音声（Apache-2.0）**：**X-ASR**（約168 MB・高速）と **Qwen3-ASR**（約941 MB・多言語）を選択ダウンロード。Silero VAD と11本ライブ波形付きで、機内モードでも音声入力が可能（Googleシステム音声は任意切替のみ）。
  > • **全画面手書き＆難読漢字検索**：指で文字が隠れない透過キャンバスで、難しい漢字の読み方を即座に表示。
  >
  > **【金融級暗号化と耐量子デュアル署名】**
  > • **SQLCipher AES-256 個人辞書**：最大10,000語登録、`kw-dict-v1` CSV/TSV/JSON・Rime・Gboard ZIP・Apple plist からの平文インポート対応。バックアップは Argon2id + XChaCha20-Poly1305 で暗号化。
  > • **自動保護＆耐量子検証**：パスワード・銀行・決済アプリでは学習を自動停止。追加パックは BLAKE3-512 / SHA-512 と **Ed25519 + NIST FIPS 204 ML-DSA-65** で二重検証します。
- **What's New（`v1.5.89`、500 文字以内）**：
  > • 軽量オフライン多言語音声エンジン TinyASR（Apache-2.0）を任意オプションとして追加：12 個のオンデマンド言語パック（各約 29–38 MB）で 18 言語と広東語に対応。
  > • 既存の X-ASR／Qwen3-ASR／Google 音声の既定動作は維持し、単一スロット排他制御で二重メモリ消費を防止。
  > • 固定 HuggingFace スナップショットを厳密サイズ＋SHA-512＋BLAKE3-512 で検証し、有界展開・音声バッファ消去・同時ダウンロード排他を強化。

---

### 1.5 한국어（`ko-KR`）
- **앱 이름 (30자 이내)**: `Keyboard-Wander 키보드`
- **간단한 설명 (80자 이내)**:
  > 기본 오프라인·광고 0 프라이버시 키보드: 두벌식/천지인, 15개국, 음성·필기, AES-256 암호화.
- **자세한 설명 (4,000자 이내)**:
  > **Keyboard-Wander**는 극대화된 개인정보 보호와 빠른 타건감을 위해 만든 순수 네이티브 Android 키보드입니다. 키보드 프로세스(`:ime`)는 **물리적으로 네트워크 0, 광고 0, 계정 없음, 구독 없음**을 원칙으로 하며 모든 입력 데이터와 개인 사전은 기기 내부에 암호화 저장됩니다.
  >
  > **【아시아·유럽 15개국(18개 배열) 오프라인 키보드】**
  > • **한국어 입력**: 표준 **두벌식**(첫 줄 위로 밀어 쌍자음 `ㅃㅉㄸㄲㅆㅒㅖ` 즉시 입력)과 **천지인 10키** 배열 모두 지원.
  > • **15개국·18개 배열(기본 전체 꺼짐)**: 일본어(12키 플릭·Mozc 한자 변환), 베트남어(Telex 영어 자동 복원·VNI), 태국어(Kedmanee), 인도네시아어, 말레이어, 필리핀어, 미얀마어, 크메르어, 라오어, 스페인어, 프랑스어(AZERTY), 독일어(QWERTZ), 포르투갈어, 이탈리아어, 러시아어(ЙЦУКЕН), 그리고 중국어(주음·병음·쌍병·오필획·번간체 변환).
  > • **빠른 전환 & 19개 언어 UI**: 3번째 언어 활성화 시 전환 키가 현재/다음 순서를 동적 표시하며, 길게 눌러 최대 5개 언어를 슬라이드 선택할 수 있습니다.
  > • **26종 테마 & 제스처**: 실시간 드래그 높이·여백 조절, 스페이스 커서 이동, 8방향 `[123]` 퀵 패드, 26종 WCAG 고대비 테마 제공.
  >
  > **【기기 내 듀얼 음성 · 전체 화면 필기 · 오프라인 번역】**
  > • **오프라인 음성(Apache-2.0)**: **X-ASR**(~168 MB) 및 **Qwen3-ASR**(~941 MB) 선택 다운로드, Silero VAD 및 11바 파형 지원. Google 시스템 음성은 사용자가 직접 켤 때만 동작합니다.
  > • **전체 화면 필기**: 손에 가려지지 않는 필기 캔버스와 희귀 한자 발음 안내, 비행기 모드 실시간 번역 지원.
  >
  > **【금고급 암호화 & 양자내성 이중 서명】**
  > • **SQLCipher AES-256 개인 사전**: 최대 10,000단어 등록, `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist 가져오기 지원. 백업 파일(`.keyboardwanderbak`)은 Argon2id + XChaCha20-Poly1305로 암호화됩니다.
  > • **자동 보안 모드 & 양자내성 검증**: 비밀번호·은행·결제 앱에서 학습 자동 중단. 모든 다운로드 팩은 BLAKE3-512 / SHA-512 및 **Ed25519 + NIST FIPS 204 ML-DSA-65** 이중 서명을 검증합니다.
- **What's New (`v1.5.89`, 500자 이내)**:
  > • 선택형 경량 오프라인 다국어 음성 엔진 TinyASR(Apache-2.0) 추가: 12개 언어팩(각 약 29–38 MB)으로 18개 언어 및 광둥어 지원.
  > • 기존 X-ASR / Qwen3-ASR / Google 시스템 음성 기본값은 그대로 유지하며, 단일 슬롯 메모리 상호 배타로 이중 RAM 사용 방지.
  > • 고정 HuggingFace 스냅샷을 정확한 크기, SHA-512, BLAKE3-512로 검증하고 제한된 압축 해제, PCM 버퍼 초기화 및 다운로드 동시성 보호를 강화했습니다.

---

### 1.6 Tiếng Việt（`vi`）
- **Tên ứng dụng (≤ 30 ký tự)**: `Keyboard-Wander Bàn phím`
- **Mô tả ngắn (≤ 80 ký tự)**:
  > Bàn phím riêng tư ngoại tuyến: Telex/VNI, 15 ngôn ngữ, giọng nói & AES-256.
- **Mô tả đầy đủ (≤ 4.000 ký tự)**:
  > **Keyboard-Wander** là bàn phím Android thuần native ưu tiên **ngoại tuyến và quyền riêng tư tuyệt đối**. Tiến trình gõ phím (`:ime`) **cách ly hoàn toàn khỏi mạng: 0 kết nối Internet, 0 quảng cáo, 0 tài khoản, 0 đăng ký trả phí**. Mọi từ vựng và dữ liệu cá nhân đều được mã hóa cục bộ trên thiết bị.
  >
  > **【15 ngôn ngữ Á - Âu ngoại tuyến (18 bố cục)】**
  > • **Tiếng Việt chuẩn**: Hỗ trợ cả **Telex** (tự khôi phục từ tiếng Anh như *coffee/error*) và **VNI** với quy tắc đặt dấu mới.
  > • **15 ngôn ngữ & 18 bố cục (tùy chọn bật)**: Nhật (12 phím Flick + chuyển Kanji Mozc), Hàn (2-Set + Cheonjiin 10 phím), Thái (Kedmanee), Indonesia, Malaysia, Philippines, Myanmar, Khmer, Lào, Tây Ban Nha, Pháp (AZERTY), Đức (QWERTZ), Bồ Đào Nha, Ý, Nga (ЙЦУКЕН), cùng tiếng Trung (Zhuyin, Pinyin, Wubi, chuyển Phồn/Giản OpenCC).
  > • **Chuyển ngôn ngữ thông minh & 19 ngôn ngữ giao diện**: Khi bật từ 3 ngôn ngữ, phím chuyển hiển thị thứ tự thực tế và cho phép giữ-trượt chọn nhanh tối đa 5 ngôn ngữ.
  > • **26 chủ đề WCAG & Cử chỉ nhanh**: Kéo chỉnh chiều cao trực tiếp, vuốt phím cách di chuyển con trỏ, bảng tắt 8 hướng `[123]` và 26 chủ đề sáng/tối tương phản cao.
  >
  > **【Giọng nói ngoại tuyến kép & Viết tay toàn màn hình】**
  > • **Giọng nói trên máy (Apache-2.0)**: Tùy chọn tải **X-ASR** (~168 MB) hoặc **Qwen3-ASR** (~941 MB) với Silero VAD và sóng âm 11 vạch, dùng được ở chế độ máy bay (giọng nói hệ thống Google chỉ bật khi bạn tự chọn).
  > • **Viết tay & Dịch ngoại tuyến**: Khung viết tay toàn màn hình không che chữ, hiện cách đọc chữ hiếm và dịch song ngữ không cần Wi-Fi.
  >
  > **【Mã hóa cấp ngân hàng & Chữ ký kép hậu lượng tử】**
  > • **Từ điển SQLCipher AES-256**: Tối đa 10.000 từ tùy chỉnh, nhập văn bản thuần `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist. Sao lưu `.keyboardwanderbak` mã hóa Argon2id + XChaCha20-Poly1305.
  > • **Giáp tự động & Xác minh hậu lượng tử**: Tự tạm dừng học từ trong ô mật khẩu/ngân hàng/ví điện tử. Mọi gói tải về đều kiểm tra BLAKE3-512 / SHA-512 và chữ ký lai **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 ký tự)**:
  > • Thêm công cụ giọng nói ngoại tuyến đa ngôn ngữ gọn nhẹ TinyASR (Apache-2.0, tùy chọn): 12 gói (~29–38 MB mỗi gói) hỗ trợ 18 ngôn ngữ và tiếng Quảng Đông.
  > • Giữ nguyên mặc định X-ASR, Qwen3-ASR và giọng nói hệ thống Google; loại trừ bộ nhớ RAM đơn khe để tránh chiếm gấp đôi.
  > • Tải từ bản chụp HuggingFace cố định, xác minh kích thước chính xác, SHA-512 và BLAKE3-512, giải nén có giới hạn, xóa sạch bộ đệm PCM và khóa tải xuống đồng thời.

---

### 1.7 ไทย（`th`）
- **ชื่อแอป (ไม่เกิน 30 ตัวอักษร)**: `Keyboard-Wander คีย์บอร์ด`
- **คำอธิบายสั้น (ไม่เกิน 80 ตัวอักษร)**:
  > คีย์บอร์ดส่วนตัวออฟไลน์ 100%: ไทยเกษมณี 15 ภาษา เสียง เขียนมือ AES-256
- **คำอธิบายฉบับเต็ม (ไม่เกิน 4,000 ตัวอักษร)**:
  > **Keyboard-Wander** คือคีย์บอร์ด Android แบบเนทีฟที่ออกแบบเพื่อ **ความเป็นส่วนตัวสูงสุดและการใช้งานออฟไลน์เป็นค่าเริ่มต้น** โปรเซสคีย์บอร์ด (`:ime`) **ตัดขาดจากเครือข่ายโดยสมบูรณ์ ไม่มีอินเทอร์เน็ต ไม่มีโฆษณา ไม่ต้องมีบัญชี และไม่มีค่าสมาชิกรายเดือน** ข้อมูลการพิมพ์และพจนานุกรมของคุณถูกเข้ารหัสไว้ในเครื่องเท่านั้น
  >
  > **【คีย์บอร์ดออฟไลน์ 15 ภาษาเอเชียและยุโรป (18 เลย์เอาต์)】**
  > • **ภาษาไทยเกษมณี**: แป้นพิมพ์ไทย 4 แถวมาตรฐาน ปัดขึ้น/ลงเพื่อพิมพ์อักษรยก (Shift) ได้ทันทีโดยไม่ต้องกด Shift บ่อย
  > • **รองรับ 15 ภาษา (ปิดไว้เป็นค่าเริ่มต้น)**: ญี่ปุ่น (12 ปุ่ม Flick + แปลงคันจิ Mozc), เกาหลี (2-Set + Cheonjiin 10 ปุ่ม), เวียดนาม (Telex/VNI), อินโดนีเซีย, มาเลย์, ฟิลิปปินส์, เมียนมา, เขมร, ลาว, สเปน, ฝรั่งเศส (AZERTY), เยอรมัน (QWERTZ), โปรตุเกส, อิตาลี และรัสเซีย (ЙЦУКЕН) พร้อมชุดภาษาจีนครบครัน (Zhuyin, Pinyin, Wubi, แปลงตัวเต็ม/ตัวย่อ OpenCC)
  > • **สลับภาษาทันใจ & UI 19 ภาษา**: เมื่อเปิดตั้งแต่ 3 ภาษา ปุ่มสลับจะแสดงลำดับจริงและกดค้างเลื่อนเลือกได้สูงสุด 5 ภาษาทันที
  > • **26 ธีม WCAG & ท่าทางลัด**: ลากปรับความสูงและระยะห่างขอบล่างแบบสด ปัด Spacebar เลื่อนเคอร์เซอร์ ทางลัด 8 ทิศทาง `[123]` และ 26 ธีมคอนทราสต์สูง
  >
  > **【เสียงออฟไลน์คู่ & เขียนด้วยมือเต็มจอ】**
  > • **แปลงเสียงบนเครื่อง (Apache-2.0)**: เลือกดาวน์โหลด **X-ASR** (~168 MB) หรือ **Qwen3-ASR** (~941 MB) พร้อม Silero VAD และคลื่นเสียง 11 แถบ ใช้งานได้แม้เปิดโหมดเครื่องบิน (เสียงระบบ Google จะทำงานเฉพาะเมื่อคุณเปิดเอง)
  > • **เขียนด้วยมือ & แปลออฟไลน์**: พื้นที่เขียนเต็มจอมองเห็นชัด พร้อมบอกคำอ่านอักษรหายากและแปลสองภาษาโดยไม่ต้องใช้ Wi-Fi
  >
  > **【การเข้ารหัสระดับธนาคาร & ลายเซ็นคู่ต้านทานควอนตัม】**
  > • **พจนานุกรม SQLCipher AES-256**: บันทึกคำเองได้สูงสุด 10,000 คำ นำเข้าไฟล์ข้อความธรรมดา `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP และ Apple plist ได้ สำรองข้อมูล `.keyboardwanderbak` เข้ารหัส Argon2id + XChaCha20-Poly1305
  > • **เกราะอัตโนมัติ & ตรวจลายเซ็นควอนตัม**: หยุดเรียนรู้คำอัตโนมัติในช่องรหัสผ่าน ธนาคาร และวอลเล็ต แพ็กเสริมทุกชุดตรวจสอบ BLAKE3-512 / SHA-512 และลายเซ็นผสม **Ed25519 + NIST FIPS 204 ML-DSA-65**
- **What's New (`v1.5.89`, ไม่เกิน 500 ตัวอักษร)**:
  > • เพิ่มเอนจินเสียงออฟไลน์หลายภาษาขนาดเบา TinyASR (Apache-2.0, ตัวเลือกเสริม): 12 แพ็ก (~29–38 MB) รองรับ 18 ภาษาและกวางตุ้ง
  > • คงค่าเริ่มต้น X-ASR, Qwen3-ASR และเสียงระบบ Google เดิม พร้อมสลับหน่วยความจำแบบช่องเดียวป้องกันใช้ RAM ซ้ำซ้อน
  > • ตรวจสอบไฟล์จากสแนปช็อต HuggingFace แบบคงที่ด้วยขนาดจริง, SHA-512 และ BLAKE3-512 คลายบีบอัดแบบจำกัดขนาด ล้างบัฟเฟอร์ PCM และกันการดาวน์โหลดชนกัน

---

### 1.8 Deutsch（`de-DE`）
- **App-Name (≤ 30 Zeichen)**: `Keyboard-Wander Tastatur`
- **Kurzbeschreibung (≤ 80 Zeichen)**:
  > Offline-Tastatur: QWERTZ, 15 Sprachen, Sprache, Handschrift & AES-256.
- **Vollständige Beschreibung (≤ 4.000 Zeichen)**:
  > **Keyboard-Wander** ist eine rein native Android-Tastatur für **kompromisslose Privatsphäre und Offline-Nutzung als Standard**. Der Eingabeprozess (`:ime`) ist **physisch vom Netzwerk isoliert: 0 Verbindungen, 0 Werbung, 0 Konto und 0 Abo**. Jeder Tastenanschlag und jedes persönliche Wort bleibt lokal verschlüsselt auf Ihrem Gerät.
  >
  > **【15 asiatische & europäische Offline-Tastaturen (18 Layouts)】**
  > • **Natives deutsches QWERTZ**: Flüssiges QWERTZ-Layout mit direktem Zugriff auf die Umlaute `ä`, `ö`, `ü`, `ß` sowie `€` und sofortigem Wechsel zwischen Ihren Favoriten.
  > • **15 Sprachen zum optionalen Aktivieren**: Japanisch (12-Tasten-Flick + Mozc-Kanji-Konvertierung), Koreanisch (2-Set + Cheonjiin 10 Tasten), Vietnamesisch (Telex mit Englisch-Rückstellung + VNI), Thailändisch (Kedmanee), Indonesisch, Malaiisch, Filipino, Birmanisch, Khmer, Laotisch, Spanisch, Französisch (AZERTY), Deutsch (QWERTZ), Portugiesisch, Italienisch, Russisch (ЙЦУКЕН) sowie vollständiges Chinesisch (Zhuyin, Pinyin, Stricheingabe, OpenCC-Konvertierung).
  > • **Schnellauswahl & 19 App-Sprachen**: Ab 3 aktiven Sprachen zeigt die Umschalttaste die reale Reihenfolge und öffnet per langem Druck eine 5-Sprachen-Schnellkapsel.
  > • **26 WCAG-Themes & Gesten**: Live-Größenanpassung per Ziehen, unterer Fehleingabe-Rand, Cursor auf der Leertaste, 8-Wege-Schnellkreuz `[123]` und 26 kontrastreiche helle/dunkle Themes.
  >
  > **【Zwei lokale Offline-Sprachmodelle & Vollbild-Handschrift】**
  > • **Offline-Sprache (Apache-2.0)**: Laden Sie bei Bedarf **X-ASR** (~168 MB) oder **Qwen3-ASR** (~941 MB) mit Silero VAD und 11-Balken-Welle herunter – funktioniert auch im Flugmodus (Google-Systemsprache bleibt optional).
  > • **Handschrift & Offline-Übersetzung**: Vollbild-Schreibfläche mit Aussprache seltener Schriftzeichen und zweisprachiger Übersetzung ohne WLAN.
  >
  > **【Bank-Standard-Verschlüsselung & Post-Quanten-Signaturen】**
  > • **SQLCipher AES-256 Wörterbuch**: Bis zu 10.000 eigene Wörter sowie Klartext-Import (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Backup `.keyboardwanderbak` verschlüsselt per Argon2id + XChaCha20-Poly1305.
  > • **Auto-Schutz & hybride Signatur**: Pausiert das Lernen in Passwort-, Banking- und Wallet-Apps. Herunterladbare Pakete prüfen BLAKE3-512 / SHA-512 sowie hybride Signaturen **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 Zeichen)**:
  > • Optionales, leichtes Offline-Sprachmodul TinyASR (Apache-2.0) hinzugefügt: 12 Abruf-Sprachpakete (je ca. 29–38 MB) für 18 Sprachen plus Kantonesisch.
  > • Bestehende X-ASR-, Qwen3-ASR- und Google-Sprachstandards bleiben unverändert; Einzelslot-Exklusivität verhindert doppelten RAM-Verbrauch.
  > • Fixierte HuggingFace-Snapshots per exakter Größe, SHA-512 und BLAKE3-512 geprüft; begrenztes Entpacken, PCM-Puffer-Nullung und Download-Sperre gehärtet.

---

### 1.9 Français（`fr-FR`）
- **Nom de l’application (≤ 30 caractères)** : `Keyboard-Wander Clavier`
- **Brève description (≤ 80 caractères)** :
  > Clavier privé hors ligne : AZERTY, 15 langues, voix, écriture & AES-256.
- **Description complète (≤ 4 000 caractères)** :
  > **Keyboard-Wander** est un clavier Android natif conçu pour une **confidentialité absolue et un fonctionnement hors ligne par défaut**. Le processus de saisie (`:ime`) est **physiquement isolé du réseau : 0 connexion, 0 publicité, 0 compte et 0 abonnement**. Chaque frappe et chaque mot personnel restent chiffrés localement sur votre appareil.
  >
  > **【15 claviers asiatiques et européens hors ligne (18 dispositions)】**
  > • **AZERTY français natif** : Disposition AZERTY fluide avec accents directs et bascule instantanée entre vos langues favorites.
  > • **15 langues à activer au choix** : Japonais (12 touches Flick + conversion Kanji Mozc), Coréen (2-Set + Cheonjiin 10 touches), Vietnamien (Telex avec restauration anglaise + VNI), Thaï (Kedmanee), Indonésien, Malais, Philippin, Birman, Khmer, Lao, Espagnol, Français (AZERTY), Allemand (QWERTZ), Portugais, Italien, Russe (ЙЦУКЕН), plus chinois complet (Zhuyin, Pinyin, Wubi, conversion OpenCC).
  > • **Sélecteur rapide & interface en 19 langues** : Dès 3 langues actives, la touche de bascule affiche l’ordre réel et propose une capsule coulissante de 5 langues par appui long.
  > • **26 thèmes WCAG & gestes efficaces** : Redimensionnement en direct, marge basse anti-erreur, curseur sur la barre d’espace, croix rapide 8 directions `[123]` et 26 thèmes clairs/sombres à fort contraste.
  >
  > **【Double moteur vocal local & écriture plein écran】**
  > • **Voix hors ligne (Apache-2.0)** : Téléchargez au choix **X-ASR** (~168 Mo) ou **Qwen3-ASR** (~941 Mo) avec Silero VAD et onde visuelle 11 barres, même en mode avion (la voix système Google reste strictement optionnelle).
  > • **Écriture manuscrite & traduction locale** : Canevas plein écran avec prononciation des sinogrammes rares et traduction bilingue sans Wi-Fi.
  >
  > **【Chiffrement bancaire & double signature post-quantique】**
  > • **Dictionnaire SQLCipher AES-256** : Jusqu’à 10 000 mots personnalisés et import texte brut `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP et Apple plist. Sauvegarde `.keyboardwanderbak` chiffrée en Argon2id + XChaCha20-Poly1305.
  > • **Bouclier auto & signatures post-quantiques** : Apprentissage figé dans les champs mot de passe, banques et portefeuilles. Paquets vérifiés par BLAKE3-512 / SHA-512 et signature hybride **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 caractères)** :
  > • Ajout du moteur vocal hors ligne multilingue léger TinyASR (Apache-2.0, en option) : 12 packs (~29–38 Mo) couvrant 18 langues et le cantonais.
  > • Les réglages par défaut X-ASR, Qwen3-ASR et Google restent inchangés ; slot RAM unique exclusif pour éviter toute double consommation.
  > • Instantanés HuggingFace figés vérifiés par taille exacte, SHA-512 et BLAKE3-512, décompression bornée, effacement PCM renforcé et exclusion mutuelle des téléchargements.

---

### 1.10 Español（`es-ES`）
- **Nombre de la app (≤ 30 caracteres)**: `Keyboard-Wander Teclado`
- **Descripción breve (≤ 80 caracteres)**:
  > Teclado privado offline: español con ñ, 15 idiomas, voz y AES-256.
- **Descripción completa (≤ 4.000 caracteres)**:
  > **Keyboard-Wander** es un teclado Android nativo creado para ofrecer **privacidad absoluta y funcionamiento sin conexión por defecto**. El proceso de escritura (`:ime`) está **físicamente aislado de la red: 0 conexiones, 0 anuncios, 0 cuentas y 0 suscripciones**. Cada pulsación y cada palabra personal permanecen cifradas localmente en tu dispositivo.
  >
  > **【15 teclados asiáticos y europeos sin conexión (18 diseños)】**
  > • **Español nativo con tecla ñ**: Diseño QWERTY fluido con `ñ` directa, tildes `á é í ó ú`, `¿` y cambio rápido entre tus idiomas favoritos.
  > • **15 idiomas opcionales**: Japonés (12 teclas Flick + conversión Kanji Mozc), coreano (2-Set + Cheonjiin 10 teclas), vietnamita (Telex con restauración inglesa + VNI), tailandés (Kedmanee), indonesio, malayo, filipino, birmano (Unicode), jemer (NiDA), laosiano, español, francés (AZERTY), alemán (QWERTZ), portugués, italiano, ruso (ЙЦУКЕН) y chino completo (Zhuyin, Pinyin, trazos, OpenCC).
  > • **Selector rápido e interfaz en 19 idiomas**: Desde 3 idiomas activos, la tecla de cambio muestra el orden real y abre una cápsula deslizante de hasta 5 idiomas con pulsación larga.
  > • **26 temas WCAG y gestos ágiles**: Ajuste de altura en vivo, margen inferior anti-toques, cursor en la barra espaciadora, cruz rápida de 8 direcciones `[123]` y 26 temas claros/oscuros de alto contraste.
  >
  > **【Doble motor de voz local y escritura a pantalla completa】**
  > • **Voz sin conexión (Apache-2.0)**: Descarga opcional de **X-ASR** (~168 MB) o **Qwen3-ASR** (~941 MB) con Silero VAD y onda de 11 barras, útil incluso en modo avión (la voz de Google es estrictamente opcional).
  > • **Escritura a mano y traducción offline**: Lienzo completo con lectura de caracteres raros y traducción bilingüe local sin Wi-Fi.
  >
  > **【Cifrado bancario y doble firma poscuántica】**
  > • **Diccionario SQLCipher AES-256**: Hasta 10.000 palabras propias e importación de texto plano (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Copia `.keyboardwanderbak` cifrada con Argon2id + XChaCha20-Poly1305.
  > • **Escudo automático y firmas poscuánticas**: Congela el aprendizaje en contraseñas, bancos y billeteras. Los paquetes se verifican con BLAKE3-512 / SHA-512 y firma híbrida **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 caracteres)**:
  > • Añadido el motor de voz sin conexión ligero y multilingüe TinyASR (Apache-2.0, opcional): 12 paquetes (~29–38 MB) para 18 idiomas y cantonés.
  > • Se mantienen intactos X-ASR, Qwen3-ASR y la voz del sistema de Google; exclusividad de ranura única para evitar doble uso de RAM.
  > • Instantáneas fijas de HuggingFace verificadas por tamaño exacto, SHA-512 y BLAKE3-512, descompresión acotada, borrado PCM reforzado y bloqueo de descargas simultáneas.

---

### 1.11 Português（`pt-BR`）
- **Nome do app (≤ 30 caracteres)**: `Keyboard-Wander Teclado`
- **Descrição curta (≤ 80 caracteres)**:
  > Teclado privado offline: 15 idiomas, voz, escrita à mão e AES-256.
- **Descrição completa (≤ 4.000 caracteres)**:
  > **Keyboard-Wander** é um teclado Android nativo feito para **privacidade absoluta e uso offline por padrão**. O processo de digitação (`:ime`) é **fisicamente isolado da rede: 0 conexões, 0 anúncios, 0 contas e 0 assinaturas**. Cada tecla pressionada e cada palavra pessoal fica criptografada localmente no seu celular.
  >
  > **【15 teclados asiáticos e europeus offline (18 layouts)】**
  > • **Português com ç e acentos**: Layout QWERTY fluido com acesso rápido a `ç`, `á`, `ã`, `â`, `é`, `ê`, `ó`, `õ` e `€`.
  > • **15 idiomas opcionais**: Japonês (12 teclas Flick + Mozc Kanji), coreano (2-Set + Cheonjiin 10 teclas), vietnamita (Telex com restauração em inglês + VNI), tailandês (Kedmanee), indonésio, malaio, filipino, birmanês (Unicode), khmer (NiDA), laosiano, espanhol, francês (AZERTY), alemão (QWERTZ), português, italiano, russo (ЙЦУКЕН) e chinês completo (Zhuyin, Pinyin, traços, OpenCC).
  > • **Troca rápida e interface em 19 idiomas**: Com 3 idiomas ativos, a tecla de troca exibe a ordem real e abre uma cápsula deslizante com até 5 idiomas ao segurar.
  > • **26 temas WCAG e gestos**: Ajuste de altura ao vivo, margem inferior anti-toque, cursor na barra de espaço, cruz rápida de 8 direções `[123]` e 26 temas claros/escuros de alto contraste.
  >
  > **【Voz offline dupla e escrita em tela cheia】**
  > • **Voz local (Apache-2.0)**: Baixe **X-ASR** (~168 MB) ou **Qwen3-ASR** (~941 MB) com Silero VAD e onda de 11 barras, mesmo em modo avião (a voz do Google é opcional).
  > • **Escrita à mão e tradução offline**: Tela cheia transparente com leitura de caracteres raros e tradução bilíngue sem Wi-Fi.
  >
  > **【Criptografia bancária e assinatura pós-quântica】**
  > • **Dicionário SQLCipher AES-256**: Até 10.000 palavras próprias e importação em texto puro (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Backup `.keyboardwanderbak` com Argon2id + XChaCha20-Poly1305.
  > • **Escudo automático e verificação pós-quântica**: Pausa o aprendizado em senhas, bancos e carteiras. Pacotes verificados por BLAKE3-512 / SHA-512 e **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 caracteres)**:
  > • Adicionado o motor de voz offline multilíngue leve TinyASR (Apache-2.0, opcional): 12 pacotes (~29–38 MB) cobrindo 18 idiomas e cantonês.
  > • Os padrões X-ASR, Qwen3-ASR e voz do sistema Google permanecem intactos, com slot único exclusivo para evitar uso duplo de RAM.
  > • Snapshots fixos do HuggingFace verificados por tamanho exato, SHA-512 e BLAKE3-512, descompactação limitada, limpeza de buffer PCM e bloqueio de downloads simultâneos.

---

### 1.12 Italiano（`it-IT`）
- **Nome dell’app (≤ 30 caratteri)**: `Keyboard-Wander Tastiera`
- **Breve descrizione (≤ 80 caratteri)**:
  > Tastiera privata offline: accenti, 15 lingue, voce e AES-256.
- **Descrizione completa (≤ 4.000 caratteri)**:
  > **Keyboard-Wander** è una tastiera Android nativa creata per **privacy assoluta e funzionamento offline predefinito**. Il processo di scrittura (`:ime`) è **fisicamente isolato dalla rete: 0 connessioni, 0 pubblicità, 0 account e 0 abbonamenti**. Ogni pressione e ogni parola personale restano cifrate localmente sul dispositivo.
  >
  > **【15 tastiere asiatiche ed europee offline (18 layout)】**
  > • **Italiano con accenti diretti**: Layout QWERTY fluido con accesso immediato a `à`, `è`, `é`, `ì`, `ò`, `ù` ed `€`.
  > • **15 lingue attivabili a scelta**: Giapponese (12 tasti Flick + conversione Kanji Mozc), coreano (2-Set + Cheonjiin 10 tasti), vietnamita (Telex con ripristino inglese + VNI), tailandese (Kedmanee), indonesiano, malese, filippino, birmano (Unicode), khmer (NiDA), laotiano, spagnolo, francese (AZERTY), tedesco (QWERTZ), portoghese, italiano, russo (ЙЦУКЕН) e cinese completo (Zhuyin, Pinyin, tratti, OpenCC).
  > • **Selettore rapido e interfaccia in 19 lingue**: Da 3 lingue attive il tasto di cambio mostra l’ordine reale e apre con pressione prolungata una capsula fino a 5 lingue.
  > • **26 temi WCAG e gesti rapidi**: Altezza regolabile live, margine anti-tocco in basso, cursore sulla barra spaziatrice, croce rapida a 8 direzioni `[123]` e 26 temi chiari/scuri ad alto contrasto.
  >
  > **【Doppio motore vocale locale e scrittura a tutto schermo】**
  > • **Voce offline (Apache-2.0)**: Scarica **X-ASR** (~168 MB) o **Qwen3-ASR** (~941 MB) con Silero VAD e onda a 11 barre, anche in modalità aereo (la voce di Google è facoltativa).
  > • **Scrittura a mano e traduzione offline**: Tela a tutto schermo con lettura di caratteri rari e traduzione bilingue senza Wi-Fi.
  >
  > **【Crittografia bancaria e doppia firma post-quantistica】**
  > • **Dizionario SQLCipher AES-256**: Fino a 10.000 parole personalizzate e importazione testo puro (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Backup `.keyboardwanderbak` Argon2id + XChaCha20-Poly1305.
  > • **Scudo automatico e firma post-quantistica**: Apprendimento sospeso su password, banche e wallet. Pacchetti verificati con BLAKE3-512 / SHA-512 e **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 caratteri)**:
  > • Aggiunto il motore vocale offline multilingue leggero TinyASR (Apache-2.0, opzionale): 12 pacchetti (~29–38 MB) per 18 lingue più cantonese.
  > • I valori predefiniti X-ASR, Qwen3-ASR e voce di sistema Google restano invariati; slot RAM singolo esclusivo per evitare doppio consumo.
  > • Snapshot fissi di HuggingFace verificati per dimensione esatta, SHA-512 e BLAKE3-512, decompressione limitata, azzeramento buffer PCM e mutua esclusione dei download.

---

### 1.13 Русский（`ru-RU`）
- **Название приложения (≤ 30 символов)**: `Keyboard-Wander Клавиатура`
- **Краткое описание (≤ 80 символов)**:
  > Офлайн-клавиатура: ЙЦУКЕН, 15 языков, голос, перо и AES-256.
- **Полное описание (≤ 4 000 символов)**:
  > **Keyboard-Wander** — нативная Android-клавиатура, созданная ради **максимальной приватности и работы офлайн по умолчанию**. Процесс ввода (`:ime`) **физически изолирован от сети: 0 подключений, 0 рекламы, 0 аккаунтов и 0 подписок**. Каждое нажатие и личный словарь остаются зашифрованными на вашем устройстве.
  >
  > **【15 азиатских и европейских офлайн-клавиатур (18 раскладок)】**
  > • **Русская раскладка ЙЦУКЕН**: Быстрый доступ к `ё` и `ъ`, мгновенное переключение между любимыми языками.
  > • **15 языков по выбору**: Японский (12 клавиш Flick + Mozc Кандзи), корейский (2-Set + Cheonjiin 10 клавиш), вьетнамский (Telex с автовосстановлением английского + VNI), тайский (Kedmanee), индонезийский, малайский, филиппинский, бирманский (Unicode), кхмерский (NiDA), лаосский, испанский, французский (AZERTY), немецкий (QWERTZ), португальский, итальянский, русский (ЙЦУКЕН), а также китайский (Чжуинь, Пиньинь, штрихи, OpenCC).
  > • **Быстрое переключение и 19 языков интерфейса**: При включении 3 языков клавиша смены показывает реальный порядок и открывает выдвижную капсулу до 5 языков при удержании.
  > • **26 тем WCAG и жесты**: Настройка высоты перетаскиванием, нижний отступ от ложных касаний, курсор на пробеле, крестовина 8 направлений `[123]` и 26 контрастных светлых/тёмных тем.
  >
  > **【Два локальных голосовых движка и рукописный ввод】**
  > • **Офлайн-голос (Apache-2.0)**: Загрузите **X-ASR** (~168 МБ) или **Qwen3-ASR** (~941 МБ) с Silero VAD и волной 11 полос — работает даже в авиарежиме (голос Google включается только вручную).
  > • **Рукописный ввод и офлайн-перевод**: Полноэкранный холст с подсказкой чтения редких иероглифов и локальным переводом без Wi-Fi.
  >
  > **【Банковское шифрование и постквантовая подпись】**
  > • **Словарь SQLCipher AES-256**: До 10 000 своих слов и импорт текста (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Резервная копия `.keyboardwanderbak` шифруется Argon2id + XChaCha20-Poly1305.
  > • **Автозащита и двойная подпись**: Обучение отключается в паролях, банках и кошельках. Пакеты проверяются BLAKE3-512 / SHA-512 и гибридной подписью **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 символов)**:
  > • Добавлен опциональный лёгкий офлайн-движок речи TinyASR (Apache-2.0): 12 языковых пакетов (~29–38 МБ) для 18 языков и кантонского.
  > • Существующие X-ASR, Qwen3-ASR и системный голос Google не затронуты; один слот памяти исключает двойное потребление ОЗУ.
  > • Фиксированные снимки HuggingFace проверяются по точному размеру, SHA-512 и BLAKE3-512; усилены ограниченная распаковка, очистка PCM-буферов и блокировка параллельных загрузок.

---

### 1.14 Bahasa Indonesia（`id`）
- **Nama aplikasi (≤ 30 karakter)**: `Keyboard-Wander Papan Ketik`
- **Deskripsi singkat (≤ 80 karakter)**:
  > Papan ketik privat luring: 15 bahasa, suara, tulisan & AES-256.
- **Deskripsi lengkap (≤ 4.000 karakter)**:
  > **Keyboard-Wander** adalah papan ketik Android native untuk **privasi maksimal dan mode luring sebagai default**. Proses mengetik (`:ime`) **terisolasi secara fisik dari jaringan: 0 koneksi internet, 0 iklan, 0 akun, dan 0 langganan**. Setiap ketikan dan kamus pribadi tetap terenkripsi di perangkat Anda.
  >
  > **【15 papan ketik Asia & Eropa luring (18 tata letak)】**
  > • **Bahasa Indonesia lancar**: QWERTY nyaman dengan akses cepat `é`/`è` untuk kata serapan dan peralihan bahasa instan.
  > • **15 bahasa opsional**: Jepang (12 tombol Flick + Kanji Mozc), Korea (2-Set + Cheonjiin 10 tombol), Vietnam (Telex + VNI), Thailand (Kedmanee), Indonesia, Melayu, Filipino, Myanmar (Unicode), Khmer (NiDA), Lao, Spanyol, Prancis (AZERTY), Jerman (QWERTZ), Portugis, Italia, Rusia (ЙЦУКЕН), serta Mandarin lengkap (Zhuyin, Pinyin, goresan, OpenCC).
  > • **Pengalih cepat & UI 19 bahasa**: Saat 3 bahasa aktif, tombol alih menampilkan urutan sebenarnya dan kapsul tahan-geser hingga 5 bahasa.
  > • **26 tema WCAG & gestur**: Atur tinggi langsung dengan seret, jarak bawah anti salah sentuh, kursor di spasi, pintasan 8 arah `[123]`, dan 26 tema kontras tinggi.
  >
  > **【Suara ganda luring & tulisan tangan layar penuh】**
  > • **Suara di perangkat (Apache-2.0)**: Unduh **X-ASR** (~168 MB) atau **Qwen3-ASR** (~941 MB) dengan Silero VAD dan gelombang 11 bar, jalan di mode pesawat (suara Google hanya opsional).
  > • **Tulisan tangan & terjemahan luring**: Kanvas layar penuh dengan pelafalan karakter langka dan terjemahan dua bahasa tanpa Wi-Fi.
  >
  > **【Enkripsi tingkat bank & tanda tangan pasca-kuantum】**
  > • **Kamus SQLCipher AES-256**: Hingga 10.000 kata pribadi serta impor teks biasa (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Cadangan `.keyboardwanderbak` memakai Argon2id + XChaCha20-Poly1305.
  > • **Pelindung otomatis & pasca-kuantum**: Menghentikan pembelajaran di sandi, bank, dan dompet. Paket diverifikasi BLAKE3-512 / SHA-512 dan **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 karakter)**:
  > • Menambahkan mesin suara offline multibahasa ringan TinyASR (Apache-2.0, opsional): 12 paket (~29–38 MB) untuk 18 bahasa dan Kanton.
  > • Pengaturan bawaan X-ASR, Qwen3-ASR, dan suara sistem Google tetap sama dengan slot RAM tunggal eksklusif agar tidak memakai memori ganda.
  > • Snapshot tetap HuggingFace diverifikasi ukuran tepat, SHA-512, dan BLAKE3-512, dekompresi terbatas, penghapusan buffer PCM, dan kunci unduhan bersamaan.

---

### 1.15 Bahasa Melayu（`ms`）
- **Nama apl (≤ 30 aksara)**: `Keyboard-Wander Papan Kekunci`
- **Perihalan ringkas (≤ 80 aksara)**:
  > Papan kekunci luar talian: 15 bahasa, suara, tulis & AES-256.
- **Perihalan penuh (≤ 4.000 aksara)**:
  > **Keyboard-Wander** ialah papan kekunci Android asli yang mengutamakan **privasi mutlak dan mod luar talian lalai**. Proses menaip (`:ime`) **terasing secara fizikal daripada rangkaian: 0 internet, 0 iklan, 0 akaun, dan 0 langganan**. Setiap tekanan kekunci dan kamus peribadi disimpan tersulit pada peranti anda.
  >
  > **【15 papan kekunci Asia & Eropah luar talian (18 susun atur)】**
  > • **Bahasa Melayu pantas**: QWERTY selesa dengan akses pantas `é`/`è` dan pertukaran bahasa serta-merta.
  > • **15 bahasa pilihan**: Jepun (12 kekunci Flick + Kanji Mozc), Korea (2-Set + Cheonjiin 10 kekunci), Vietnam (Telex + VNI), Thai (Kedmanee), Indonesia, Melayu, Filipino, Myanmar (Unicode), Khmer (NiDA), Lao, Sepanyol, Perancis (AZERTY), Jerman (QWERTZ), Portugis, Itali, Rusia (ЙЦУКЕН), serta Cina lengkap (Zhuyin, Pinyin, coretan, OpenCC).
  > • **Penukar pantas & UI 19 bahasa**: Apabila 3 bahasa aktif, kekunci tukar memaparkan susunan sebenar dan kapsul tekan-leret sehingga 5 bahasa.
  > • **26 tema WCAG & gerak isyarat**: Seret ketinggian secara langsung, ruang bawah elak tersentuh, kursor di ruang, pintasan 8 arah `[123]`, dan 26 tema kontras tinggi.
  >
  > **【Suara dwi luar talian & tulisan tangan skrin penuh】**
  > • **Suara pada peranti (Apache-2.0)**: Muat turun **X-ASR** (~168 MB) atau **Qwen3-ASR** (~941 MB) dengan Silero VAD dan gelombang 11 bar, berfungsi dalam mod pesawat (suara Google pilihan sahaja).
  > • **Tulisan tangan & terjemahan luar talian**: Kanvas penuh dengan bacaan aksara jarang dan terjemahan dwi-bahasa tanpa Wi-Fi.
  >
  > **【Penyulitan tahap bank & dwi-tandatangan pasca-kuantum】**
  > • **Kamus SQLCipher AES-256**: Sehingga 10,000 perkataan tersuai dan import teks biasa (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Sandaran `.keyboardwanderbak` disulitkan Argon2id + XChaCha20-Poly1305.
  > • **Perisai automatik & pasca-kuantum**: Menghentikan pembelajaran dalam kata laluan, bank dan dompet. Pakej disahkan oleh BLAKE3-512 / SHA-512 dan **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 aksara)**:
  > • Menambah enjin suara luar talian berbilang bahasa ringan TinyASR (Apache-2.0, pilihan): 12 pek (~29–38 MB) meliputi 18 bahasa serta Kantonis.
  > • Tetapan lalai X-ASR, Qwen3-ASR dan suara sistem Google kekal tidak berubah dengan slot RAM tunggal eksklusif untuk mengelak penggunaan berganda.
  > • Syot kilat tetap HuggingFace disahkan dengan saiz tepat, SHA-512 dan BLAKE3-512, penyahmampatan terhad, pembersihan penimbal PCM dan kunci muat turun serentak.

---

### 1.16 Filipino（`fil`）
- **Pangalan ng app (≤ 30 character)**: `Keyboard-Wander Keyboard`
- **Maikling paglalarawan (≤ 80 character)**:
  > Offline keyboard: ñ, 15 wika, boses, sulat-kamay at AES-256.
- **Buong paglalarawan (≤ 4.000 character)**:
  > Ang **Keyboard-Wander** ay isang purong native na Android keyboard para sa **ganap na privacy at offline-una na paggamit**. Ang proseso ng pag-type (`:ime`) ay **pisikal na nakahiwalay sa internet: 0 koneksiyon, 0 ads, 0 account, at 0 subscription**. Bawat pindot at personal na salita ay naka-encrypt nang lokal sa iyong telepono.
  >
  > **【15 offline na keyboard sa Asya at Europa (18 layout)】**
  > • **Filipino na may ñ**: Mabilis na akses sa `ñ`/`Ñ` at mga tuldik (`á é í ó ú`) para sa natural na pag-type.
  > • **15 opsyonal na wika**: Hapon (12-key Flick + Mozc Kanji), Koreano (2-Set + Cheonjiin 10-key), Vietnamese (Telex + VNI), Thai (Kedmanee), Indonesian, Malay, Filipino, Myanmar (Unicode), Khmer (NiDA), Lao, Espanyol, Pranses (AZERTY), Aleman (QWERTZ), Portugis, Italyano, Ruso (ЙЦУКЕН), at kumpletong Chinese (Zhuyin, Pinyin, stroke, OpenCC).
  > • **Mabilis na tagapagpalit at 19 na wikang UI**: Kapag may 3 aktibong wika, ipinapakita ng switch key ang totoong pagkakasunod-sunod at kapsula na hanggang 5 wika kapag hinawakan nang matagal.
  > • **26 na WCAG tema at kilos**: Live na pag-drag ng taas, espasyo sa baba iwas maling pindot, cursor sa spacebar, 8-way na `[123]` menu, at 26 na mataas na contrast na tema.
  >
  > **【Dalawang offline voice engine at sulat-kamay】**
  > • **Boses sa aparato (Apache-2.0)**: I-download ang **X-ASR** (~168 MB) o **Qwen3-ASR** (~941 MB) na may Silero VAD at 11-bar waveform, gumagana sa airplane mode (opsyonal lang ang Google Voice).
  > • **Buong-screen na sulat-kamay at salin**: Malinaw na canvas na may bigkas ng bihirang titik at pagsasalin nang walang Wi-Fi.
  >
  > **【Encryption na antas-bangko at post-quantum】**
  > • **SQLCipher AES-256 diksyunaryo**: Hanggang 10,000 sariling salita at plain text import (`kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist). Backup `.keyboardwanderbak` gamit ang Argon2id + XChaCha20-Poly1305.
  > • **Auto-armor at post-quantum na lagda**: Humihinto ang pagkatuto sa password, bangko, at wallet apps. Lahat ng pakete ay sinusuri ng BLAKE3-512 / SHA-512 at **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 character)**:
  > • Nagdagdag ng opsyonal na magaan at offline na TinyASR voice engine (Apache-2.0): 12 pack (~29–38 MB bawat isa) para sa 18 wika at Cantonese.
  > • Hindi ginalaw ang default na X-ASR, Qwen3-ASR, at Google system voice; single-slot RAM exclusivity upang maiwasan ang dobleng gamit ng memory.
  > • Naka-pin na HuggingFace snapshot na sinusuri sa eksaktong laki, SHA-512, at BLAKE3-512, may limitasyong decompression, pag-zero ng PCM buffer, at download lock.

---

### 1.17 မြန်မာ（`my-MM`）
- **အက်ပ်အမည် (≤ 30 စာလုံး)**: `Keyboard-Wander ကီးဘုတ်`
- **အတိုချုံးဖော်ပြချက် (≤ 80 စာလုံး)**:
  > အော့ဖ်လိုင်း Unicode ကီးဘုတ်: 15 ဘာသာ၊ အသံ၊ လက်ရေးနှင့် AES-256။
- **အပြည့်အစုံဖော်ပြချက် (≤ 4,000 စာလုံး)**:
  > **Keyboard-Wander** သည် **ကိုယ်ရေးလုံခြုံမှုနှင့် အော့ဖ်လိုင်း အသုံးပြုမှုကို ဦးစားပေးသော** Android ကီးဘုတ် ဖြစ်ပါသည်။ စာရိုက်ပရိုဆက် (`:ime`) သည် **အင်တာနက်နှင့် လုံးဝ ဖြတ်တောက်ထားပြီး ချိတ်ဆက်မှု 0၊ ကြော်ငြာ 0၊ အကောင့်မလို၊ လစဉ်ကြေးမရှိ** ဖြစ်ပါသည်။
  >
  > **【မြန်မာ Unicode စံစနစ်နှင့် 15 ဘာသာ အော့ဖ်လိုင်း ကီးဘုတ်】**
  > • **မြန်မာ Unicode စံစနစ် (Zawgyi မပါပါ)**: သရနှင့် ဗျည်း အလိုအလျောက် စီပေးပြီး မှားရိုက်မှု နည်းစေပါသည်။
  > • **15 ဘာသာ ရွေးချယ်အသုံးပြုနိုင် (18 လက်ကွက်)**: ဂျပန် (12-key Flick + Mozc), ကိုရီးယား (2-Set + Cheonjiin), ဗီယက်နမ် (Telex + VNI), ထိုင်း (Kedmanee), အင်ဒိုနီးရှား, မလေး, ဖိလစ်ပိုင်, မြန်မာ, ခမာ (NiDA), လာအို, စပိန်, ပြင်သစ် (AZERTY), ဂျာမန် (QWERTZ), ပေါ်တူဂီ, အီတလီ, ရုရှား (ЙЦУКЕН) နှင့် တရုတ်ဘာသာ (Zhuyin, Pinyin, OpenCC)။
  > • **အမြန်ပြောင်းခလုတ်နှင့် 19 ဘာသာ UI**: ဘာသာ 3 ခု ဖွင့်ထားပါက ပြောင်းခလုတ်ကို ဖိထားပြီး 5 ဘာသာအထိ အမြန်ရွေးနိုင်ပါသည်။
  > • **WCAG 26 မျိုးနှင့် လက်ဟန်ထိန်းချုပ်မှု**: အရွယ်အစား ဆွဲပြင်ခြင်း၊ အောက်ခြေ မှားနှိပ်မှုကာကွယ်၊ Spacebar cursor၊ 8 လမ်းညွှန် `[123]` နှင့် WCAG အရောင် 26 မျိုး။
  >
  > **【စက်တွင်း အသံစနစ် နှစ်မျိုးနှင့် လက်ရေး】**
  > • **အော့ဖ်လိုင်း အသံ (Apache-2.0)**: **X-ASR** (~168 MB) သို့မဟုတ် **Qwen3-ASR** (~941 MB) ကို ဒေါင်းလုဒ်ဆွဲ၍ လေယာဉ်ပျံမုဒ်တွင် သုံးနိုင်ပါသည် (Google အသံသည် ရွေးချယ်မှုသာ ဖြစ်သည်)။
  > • **ဖန်သားပြင်အပြည့် လက်ရေးနှင့် ဘာသာပြန်**: ရှားပါးစာလုံး အသံထွက်နှင့် Wi-Fi မလိုသော ဘာသာပြန်စနစ် ပါဝင်သည်။
  >
  > **【ဘဏ်အဆင့် ကုဒ်ဝှက်မှုနှင့် ကွမ်တမ်လွန် လက်မှတ်】**
  > • **SQLCipher AES-256 အဘိဓာန်**: ကိုယ်ပိုင်စကားလုံး 10,000 အထိ၊ `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist တင်သွင်းနိုင်ပြီး `.keyboardwanderbak` ကို Argon2id + XChaCha20-Poly1305 ဖြင့် ကုဒ်ဝှက်ပါသည်။
  > • **အလိုအလျောက် ကာကွယ်မှုနှင့် လက်မှတ်**: စကားဝှက်၊ ဘဏ်နှင့် ပိုက်ဆံအိတ် အက်ပ်များတွင် သင်ယူမှု ရပ်ဆိုင်းပေးပြီး ပက်ကေ့ချ်များကို BLAKE3-512 / SHA-512 နှင့် **Ed25519 + NIST FIPS 204 ML-DSA-65** ဖြင့် စစ်ဆေးပါသည်။
- **What's New (`v1.5.89`, ≤ 500 စာလုံး)**:
  > • ပေါ့ပါးသော အော့ဖ်လိုင်း ဘာသာစကားစုံ အသံအင်ဂျင် TinyASR (Apache-2.0) ထပ်ထည့်ပြီး (12 ထုပ်၊ တစ်ထုပ် ~29–38 MB၊ ဘာသာစကား 18 မျိုး + ကန်တုံ)။
  > • လက်ရှိ X-ASR / Qwen3-ASR နှင့် Google စနစ်အသံ မူလသတ်မှတ်ချက် မပြောင်းဘဲ RAM နှစ်ဆ မသုံးစေရန် တစ်ကွက်တည်း စီမံထားသည်။
  > • HuggingFace ပုံသေ Snapshot ကို အရွယ်အစား၊ SHA-512 နှင့် BLAKE3-512 တို့ဖြင့် စစ်ဆေးပြီး PCM ဘာဖာ ရှင်းလင်းမှုနှင့် ဒေါင်းလုဒ် တစ်ပြိုင်နက်မဖြစ်စေရန် အားဖြည့်ထားသည်။

---

### 1.18 ខ្មែរ（`km-KH`）
- **ឈ្មោះកម្មវិធី (≤ 30 តួអក្សរ)**: `Keyboard-Wander ក្តារចុច`
- **ការពិពណ៌នាខ្លី (≤ 80 តួអក្សរ)**:
  > ក្តារចុចខ្មែរ NiDA ក្រៅបណ្តាញ: 15 ភាសា, សំឡេង, សរសេរដៃ AES-256។
- **ការពិពណ៌នាពេញលេញ (≤ 4,000 តួអក្សរ)**:
  > **Keyboard-Wander** គឺជាក្តារចុច Android ដើមដែលផ្តោតលើ **ឯកជនភាពខ្ពស់បំផុត និងដំណើរការក្រៅបណ្តាញជាលំនាំដើម**។ ដំណើរការវាយអក្សរ (`:ime`) **ដាច់ដោយឡែកពីអ៊ីនធឺណិតទាំងស្រុង៖ គ្មានបណ្តាញ គ្មានពាណិជ្ជកម្ម គ្មានគណនី និងគ្មានការជាវប្រចាំខែ**។
  >
  > **【ក្តារចុចខ្មែរ NiDA និង 15 ភាសាក្រៅបណ្តាញ (18 ប្លង់)】**
  > • **ខ្មែរ NiDA Unicode**: គាំទ្រព្យញ្ជនៈ 33 ស្រៈ និងជើង `្` ជាមួយការតម្រៀបអក្សរឆ្លាតវៃ។
  > • **15 ភាសាតាមតម្រូវការ**: ជប៉ុន (12 គ្រាប់ Flick + Mozc), កូរ៉េ (2-Set + Cheonjiin), វៀតណាម (Telex + VNI), ថៃ (Kedmanee), ឥណ្ឌូនេស៊ី, ម៉ាឡេ, ហ្វីលីពីន, មីយ៉ាន់ម៉ា (Unicode), ខ្មែរ, ឡាវ, អេស្ប៉ាញ, បារាំង (AZERTY), អាល្លឺម៉ង់ (QWERTZ), ព័រទុយហ្គាល់, អ៊ីតាលី, រុស្ស៊ី (ЙЦУКЕН) និងចិន (Zhuyin, Pinyin, OpenCC)។
  > • **ប្តូររហ័ស និង UI 19 ភាសា**: ពេលបើក 3 ភាសា សង្កត់គ្រាប់ប្តូរដើម្បីជ្រើសរហូតដល់ 5 ភាសាភ្លាមៗ។
  > • **រចនាប័ទ្ម WCAG 26 និងកាយវិការ**: អូសកែកម្ពស់ផ្ទាល់ គម្លាតការពារចុចខុស ផ្លូវកាត់ 8 ទិស `[123]` និង 26 រចនាប័ទ្ម។
  >
  > **【សំឡេងក្រៅបណ្តាញទ្វេ និងសរសេរដៃពេញអេក្រង់】**
  > • **សំឡេងលើឧបករណ៍ (Apache-2.0)**: ទាញយក **X-ASR** (~168 MB) ឬ **Qwen3-ASR** (~941 MB) ប្រើបានទោះបីបើកម៉ូដយន្តហោះ (Google ជម្រើសប៉ុណ្ណោះ)។
  > • **សរសេរដៃ និងបកប្រែក្រៅបណ្តាញ**: បង្ហាញការអានអក្សរកម្រ និងបកប្រែពីរភាសាដោយគ្មាន Wi-Fi។
  >
  > **【អ៊ិនគ្រីបកម្រិតធនាគារ និងហត្ថលេខាក្រោយក្វាន់តុំ】**
  > • **វចនានុក្រម SQLCipher AES-256**: រហូតដល់ 10,000 ពាក្យផ្ទាល់ខ្លួន និងនាំចូល `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist។ បម្រុងទុក `.keyboardwanderbak` អ៊ិនគ្រីប Argon2id + XChaCha20-Poly1305។
  > • **ការពារស្វ័យប្រវត្តិ និងហត្ថលេខា**: ឈប់រៀនក្នុងពាក្យសម្ងាត់ ធនាគារ និងកាបូប។ កញ្ចប់ផ្ទៀងផ្ទាត់ BLAKE3-512 / SHA-512 និង **Ed25519 + NIST FIPS 204 ML-DSA-65**។
- **What's New (`v1.5.89`, ≤ 500 តួអក្សរ)**:
  > • បន្ថែមម៉ាស៊ីនសំឡេងក្រៅបណ្ដាញពហុភាសាស្រាល TinyASR (Apache-2.0, ជម្រើស)៖ 12 កញ្ចប់ (~29–38 MB) គាំទ្រ 18 ភាសា និងកាតាំង។
  > • រក្សាលំនាំដើម X-ASR, Qwen3-ASR និងសំឡេងប្រព័ន្ធ Google ដដែល ដោយប្រើរន្ធ RAM តែមួយការពារការប្រើអង្គចងចាំទ្វេដង។
  > • ផ្ទៀងផ្ទាត់ snapshot HuggingFace ថេរតាមទំហំពិត, SHA-512 និង BLAKE3-512 ពន្លាមានដែនកំណត់ លាងសម្អាត PCM buffer និងចាក់សោការទាញយកស្របគ្នា។

---

### 1.19 ລາວ（`lo-LA`）
- **ຊື່ແອັບ (≤ 30 ຕົວອັກສອນ)**: `Keyboard-Wander ແປ້ນພິມ`
- **ຄຳອະທິບາຍສັ້ນ (≤ 80 ຕົວອັກສອນ)**:
  > ແປ້ນພິມລາວອອບໄລນ໌: 15 ພາສາ, ສຽງ, ຂຽນດ້ວຍມື ແລະ AES-256.
- **ຄຳອະທິບາຍເຕັມ (≤ 4,000 ຕົວອັກສອນ)**:
  > **Keyboard-Wander** ແມ່ນແປ້ນພິມ Android ແທ້ທີ່ເນັ້ນ **ຄວາມເປັນສ່ວນຕົວສູງສຸດ ແລະ ໃຊ້ງານອອບໄລນ໌ເລີ່ມຕົ້ນ**. ໂປຣເຊສແປ້ນພິມ (`:ime`) **ຕັດຂາດຈາກເນັດ: 0 ການເຊື່ອມຕໍ່, 0 ໂຄສະນາ, 0 ບັນຊີ ແລະ 0 ຄ່າສະມາຊິກ**.
  >
  > **【ແປ້ນພິມລາວ Unicode ແລະ 15 ພາສາອອບໄລນ໌ (18 ແບບ)】**
  > • **ລາວ Unicode ມາດຕະຖານ**: ຄົບຖ້ວນ ພະຍັນຊະນະ, `ໜ`/`ໝ`, ສະຫຼະ ແລະ ວັນນະຍຸດ ພ້ອມຈັດລຽງອັດຕະໂນມັດ.
  > • **15 ພາສາເລືອກເປີດໄດ້**: ຍີ່ປຸ່ນ (12 ປຸ່ມ Flick + Mozc), ເກົາຫຼີ (2-Set + Cheonjiin), ຫວຽດນາມ (Telex + VNI), ໄທ (Kedmanee), ອິນໂດເນເຊຍ, ມາເລ, ຟີລິບປິນ, ມຽນມາ (Unicode), ຂະແມ (NiDA), ລາວ, ແອັດສະປາຍ, ຝຣັ່ງ (AZERTY), ເຢຍລະມັນ (QWERTZ), ປອກຕຸຍການ, ອິຕາລີ, ຣັດເຊຍ (ЙЦУКЕН) ແລະ ຈີນ (Zhuyin, Pinyin, OpenCC).
  > • **ສະຫຼັບໄວ ແລະ UI 19 ພາສາ**: ເມື່ອເປີດ 3 ພາສາ ກົດຄ້າງປຸ່ມສະຫຼັບເພື່ອເລືອກສູງສຸດ 5 ພາສາທັນທີ.
  > • **26 ຊຸດສີ WCAG ແລະ ທ່າທາງ**: ລາກປັບຄວາມສູງສົດ, ຂອບກັນກົດຜິດ, ທາງລັດ 8 ທິດ `[123]` ແລະ 26 ຊຸດສີ.
  >
  > **【ສຽງອອບໄລນ໌ຄູ່ ແລະ ຂຽນດ້ວຍມືເຕັມຈໍ】**
  > • **ສຽງໃນເຄື່ອງ (Apache-2.0)**: ດາວໂຫຼດ **X-ASR** (~168 MB) ຫຼື **Qwen3-ASR** (~941 MB) ໃຊ້ໄດ້ໃນໂໝດຍົນ (Google ເປັນພຽງທາງເລືອກ).
  > • **ຂຽນດ້ວຍມື ແລະ ແປພາສາອອບໄລນ໌**: ສະແດງຄຳອ່ານຕົວອັກສອນຫາຍາກ ແລະ ແປສອງພາສາໂດຍບໍ່ໃຊ້ Wi-Fi.
  >
  > **【ເຂົ້າລະຫັດລະດັບທະນາຄານ ແລະ ລາຍເຊັນຫຼັງຄວັນຕັມ】**
  > • **ວັດຈະນານຸກົມ SQLCipher AES-256**: ບັນທຶກຄຳເອງ 10,000 ຄຳ ແລະ ນຳເຂົ້າ `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, Apple plist. ສຳຮອງ `.keyboardwanderbak` ດ້ວຍ Argon2id + XChaCha20-Poly1305.
  > • **ປ້ອງກັນອັດຕະໂນມັດ ແລະ ລາຍເຊັນ**: ຢຸດຮຽນໃນລະຫັດຜ່ານ, ທະນາຄານ ແລະ ກະເປົາເງິນ. ແພັກເກດກວດສອບ BLAKE3-512 / SHA-512 ແລະ **Ed25519 + NIST FIPS 204 ML-DSA-65**.
- **What's New (`v1.5.89`, ≤ 500 ຕົວອັກສອນ)**:
  > • ເພີ່ມເຄື່ອງຈັກສຽງອອບໄລນ໌ຫຼາຍພາສາຂະໜາດເບົາ TinyASR (Apache-2.0, ທາງເລືອກ): 12 ແພັກ (~29–38 MB) ຮອງຮັບ 18 ພາສາ ແລະ ກວາງຕຸ້ງ.
  > • ຄົງຄ່າເລີ່ມຕົ້ນ X-ASR, Qwen3-ASR ແລະ ສຽງລະບົບ Google ເດີມ ດ້ວຍສະລັອດ RAM ດຽວເພື່ອປ້ອງກັນການໃຊ້ໜ່ວຍຄວາມຈຳສອງເທົ່າ.
  > • ກວດສອບ snapshot HuggingFace ຄົງທີ່ດ້ວຍຂະໜາດຈິງ, SHA-512 ແລະ BLAKE3-512 ແຕກໄຟລ໌ແບບຈຳກັດຂະໜາດ ລ້າງ PCM buffer ແລະ ກັນການດາວໂຫຼດຊ້ອນ.

---

### 1.20 自訂商店資訊（Custom Store Listings — 依國家／地區分流）

Play Console → **商店發布 → 自訂商店資訊** 可依「國家／地區」覆寫主要商店頁。以下列出建議建立的 2 組國家分流規則與對應圖包（`store-assets/custom/<slug>/` 不鏡像至官網）：

| 規則類型 | Play Console 目標國家／語系 | 預設圖包路徑 | 主打賣點 |
| :--- | :--- | :--- | :--- |
| **主要商店資訊** | 全球未匹配國家（完整 19 語系：`zh-TW`, `zh-CN`, `en-US`, `ja-JP`, `ko-KR`, `vi`, `th`, `de-DE`, `fr-FR`, `es-ES`, `pt-BR`, `it-IT`, `ru-RU`, `id`, `ms`, `fil`, `my-MM`, `km-KH`, `lo-LA`） | `store-assets/i18n/<slug>/` | 各語系原生主鍵盤＋離線隱私＋AES-256 |
| **自訂商店頁 #1（`sea-en`）** | 新加坡（SG）、馬來西亞（MY）、菲律賓（PH） | `store-assets/custom/sea-en/` | 英文／中文（拼音・五筆畫）／馬來／印尼／菲律賓多語離線秒切 |
| **自訂商店頁 #2（`hk-mo`）** | 香港（HK）、澳門（MO）（亦可直接上傳為主要商店資訊之 `zh-HK`） | `store-assets/custom/hk-mo/` | 2.9 萬字五筆畫＋全螢幕草書手寫＋離線粵語語音（Qwen3-ASR）＋繁簡互轉 |

#### 1.20.1 東南亞英語多語市場（`sea-en` — SG / MY / PH）
- **App Name (≤ 30 chars)**: `Keyboard-Wander Keyboard`（24 chars）
- **Short Description (≤ 80 chars)**:
  > Offline keyboard: EN, 中文, BM, ID, FIL, voice & AES-256 privacy.
- **Full Description (≤ 4,000 chars)**:
  > **Keyboard-Wander** is a pure native Android keyboard designed for **multilingual typing across Singapore, Malaysia, and the Philippines** — with **offline-first privacy and zero telemetry**. The typing process (`:ime`) is **physically air-gapped: zero network libraries, zero ads, zero accounts, and zero subscriptions**.
  >
  > **【Instant EN · 中文 · Malay · Indonesian · Filipino Switching】**
  > • **Made for Multilingual Chats**: Switch effortlessly between English (QWERTY with glide typing), Chinese (Full Pinyin, 4 Double Pinyin, 29,000-character 5-Stroke, Zhuyin & OpenCC Trad/Simp), Malay, Indonesian, and Filipino — plus 10 more Asian & European offline keyboards (18 layouts total, opt-in).
  > • **Dynamic 5-Language Quick Capsule**: Once a 3rd language is enabled, the switch key displays your actual cycle order and opens a hold-and-slide capsule for up to 5 languages in one motion.
  > • **26 Accessible Themes & Gestures**: Live drag resizing, bottom anti-mistouch lift, spacebar cursor swipe, backspace word delete, 8-way `[123]` quick flick cross, and 26 WCAG high-contrast themes.
  >
  > **【On-Device Dual Voice & Handwriting (Optional System Voice)】**
  > • **Offline Voice Engines (Apache-2.0)**: Download **X-ASR** (~168 MB, fast ZH/EN with punctuation) or **Qwen3-ASR** (~941 MB, multilingual/Cantonese/dialects) with Silero VAD and an 11-bar waveform. Works in airplane mode; Google system voice stays off unless you enable it.
  > • **Fullscreen Handwriting & Offline Translate**: Floating ink canvas with rare-character readings and on-device bilingual translation with no Wi-Fi needed.
  >
  > **【Vault-Grade Encryption & Post-Quantum Verification】**
  > • **Air-Gapped `:ime` Process**: Build-verified zero-network isolation with Direct Boot read-only safe typing before unlock.
  > • **SQLCipher AES-256 Dictionary**: Up to 10,000 custom words plus plaintext `kw-dict-v1` CSV/TSV/JSON, Rime, Gboard ZIP, and Apple plist import. Backups export as `.keyboardwanderbak` (Argon2id + XChaCha20-Poly1305).
  > • **Auto-Armor & Post-Quantum Signatures**: Freezes learning on password, banking, wallet, and password-manager apps. Packs verify BLAKE3-512 / SHA-512 plus hybrid **Ed25519 + NIST FIPS 204 ML-DSA-65** signatures.
- **What's New (`v1.5.89`, ≤ 500 chars)**:
  > • Added optional TinyASR lightweight offline multilingual voice engine (Apache-2.0, zero R2): 12 on-demand packs (~29–38 MB each) covering 18 languages plus Cantonese.
  > • Existing X-ASR, Qwen3-ASR, and Google system speech defaults stay untouched with strict single-slot RAM exclusivity.
  > • Pinned HuggingFace snapshots verified by exact size, SHA-512, and BLAKE3-512 with bounded decompression, stronger PCM buffer zeroing, and download mutual exclusion.
- **Play Console 多語防回退提醒**：建立 `sea-en` 自訂商店頁時，**務必同步在該自訂頁內新增 `zh-CN`（沿用 §1.2 ＋ `store-assets/i18n/zh-cn/`）、`zh-TW`（沿用 §1.1 ＋ `store-assets/i18n/zh-tw/`）、`ms`（沿用 §1.15 ＋ `store-assets/i18n/ms/`）與 `fil`（沿用 §1.16 ＋ `store-assets/i18n/fil/`）翻譯**，避免新加坡／馬來西亞／菲律賓的中文、馬來文或菲律賓文介面用戶回退看到英文預設頁。

#### 1.20.2 香港／澳門繁體市場（`hk-mo` — HK / MO 或主要商店資訊 `zh-HK`）
- **應用程式名稱（≤ 30 字元）**：`鍵盤漫遊 Keyboard-Wander 輸入法`（24 chars；不含「注音輸入法」）
- **簡短說明（≤ 80 字元）**：
  > 預設離線私隱輸入法：零聯網零廣告、五筆畫、手寫、離線粵語語音與 AES-256。
- **完整說明（≤ 4,000 字元）**：
  > **鍵盤漫遊（Keyboard-Wander）** 是一款為私隱與順暢手感而生的純原生 Android 輸入法（**預設離線優先 Offline-First**）。鍵盤打字進程本體（`:ime`）**物理零網路連線、零廣告、零帳號、零訂閱陷阱**——你的每一次按鍵打字與個人字典，全部加密留在手機本地。
  >
  > **【五筆畫・手寫・離線粵語語音・15 國鍵盤】**
  > • **2.9 萬字五筆畫輸入（`一丨丿丶┐`）**：單手輕鬆點按並支援萬用「通配」鍵查字，忘記筆順或生僻字亦可一鍵切換全螢幕手寫。
  > • **全螢幕草書手寫與讀音反查**：透明書寫畫布不擋手，生僻字即時顯示讀音與候選字；飛航模式照常可用。
  > • **兩岸三地繁簡互轉與多元輸入**：工具列一鍵 `[繁 / 簡]` 切換（OpenCC），另內建拼音、雙拼（小鶴／自然碼／微軟／國標）、注音與英文離線滑行輸入。
  > • **15 國亞歐離線鍵盤（18 種版面，預設全關）**：日文 12 鍵五十音 Flick＋Mozc 漢字轉換、韓文 2-Set／天地人 10 鍵、越南文 Telex／VNI、泰文 Kedmanee、印／馬／菲／緬／高棉／寮及西／法／德／葡／意／俄；啟用第 3 語系後支援長按滑選最多 5 語快選膠囊，App 介面支援 19 種語言。
  > • **高效手勢與 26 套主題**：空白鍵滑移游標、退格鍵整詞刪除、8 向十字 `[123]` 快捷盤、現場拖拉調高度與 26 套 WCAG 高對比深淺主題。
  >
  > **【離線雙款語音引擎 · 支援粵語與中英混說】**
  > • **完全離線語音包（Apache-2.0）**：可選下載 **Qwen3-ASR 旗艦多語**（~941 MB，支援**粵語／中英混說**與多國語言，建議 12 GB+ RAM）與 **X-ASR 中英主力**（~168 MB，極速中英混說＋自動標點），配 Silero VAD 降噪與 11 條動態波紋；辨識後記憶體立即歸零，亦可自主切換 Google 系統語音。
  > • **離線雙語即時翻譯**：邊打字邊本機翻譯成多國語言，旅行與跨語溝通免連網。
  >
  > **【銀行金庫級加密 ＆ 抗量子雙簽章】**
  > • **物理零聯網 `:ime` 進程**：編譯期強制檢查零網路庫、零廣告與零追蹤碼，支援開機鎖屏 Direct Boot 唯讀安全輸入。
  > • **SQLCipher AES-256 個人字典與換機備份**：上限 10,000 筆自造詞，支援純文字 `kw-dict-v1` CSV/TSV/JSON、Rime、Gboard ZIP 與 Apple plist 匯入；`.keyboardwanderbak` 備份採 Argon2id + XChaCha20-Poly1305 端對端加密，零雲端帳號。
  > • **密碼／銀行自動裝甲與抗量子驗證**：進入密碼框、銀行、支付與錢包 App 自動凍結學習；離線套件皆經 BLAKE3-512 / SHA-512 與 **Ed25519 + NIST FIPS 204 ML-DSA-65** 雙簽章核驗。
- **What's New（`v1.5.89`，500 字內）**：
  > • 新增選配 TinyASR 輕量離線多語語音引擎（Apache-2.0，零 R2 儲存）：提供 12 個按需語言包（單包約 29–38 MB），支援粵語（約 38 MB）及 18 國語言。
  > • 不影響現有 X-ASR／Qwen3-ASR 與 Google 系統語音預設體驗，採單槽記憶體互斥防雙倍 RAM 佔用。
  > • 直載鎖定 HuggingFace 快照，經精確大小、SHA-512 與 BLAKE3-512 雙雜湊驗證與有界解壓，並強化原生音訊緩衝即時清零與下載器互斥保護。
- **誠實揭露與多語防回退提醒**：本版 **未內建倉頡、速成與粵拼**（文案與截圖皆據實主打「五筆畫＋全螢幕草書手寫＋離線粵語語音 Qwen3-ASR」）；在 Play Console 建立 `hk-mo` 自訂商店頁時，**務必同步在該自訂頁內新增 `en-US`（沿用 §1.3 ＋ `store-assets/i18n/en/`）翻譯**，避免香港英文介面用戶回退看到中文預設頁。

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
3. **前景服務宣告（`FOREGROUND_SERVICE_DATA_SYNC`，自 `v1.5.87` 起）**：
   - `VoiceModelDownloadService` 僅存在於主程式設定頁（`:app-settings`），物理隔離於 `:ime` 與 `:offline_ai` 之外；僅在使用者主動點擊下載選用離線語音模型包（`X-ASR` / `Qwen3-ASR`）時啟動，顯示即時進度通知並於完成、失敗或逾時（`onTimeout`）立即停止。
   - 若 Play Console **應用程式內容 → 前景服務權限** 要求補填宣告，用途請選「使用者主動發起的資料同步／下載」，並說明可離線中斷重試、不影響鍵盤零聯網運作（實際表單欄位以 Play Console 顯示為準）。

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
.\gradlew.bat :app:bundleRelease
```
