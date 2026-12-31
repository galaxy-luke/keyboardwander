# Google Play 上架資料包 — 鍵盤漫遊（Keyboard-Wander）

> **套件識別碼（上架後永久鎖定）**：`com.keyboardwander.ime`
> **目標平台**：Android 9+（`minSdk = 28`, `targetSdk = 37`, 100% 16 KB ELF 頁面對齊）
> **命名原則**：台灣（`zh-TW`）標題保留「**注音輸入法**」，其餘 8 國語系與自訂商店頁標題僅使用當地「**輸入法 / Keyboard**」名稱；注音／拼音／五筆畫／多國鍵盤等關鍵字統一置入簡短說明、完整說明與 Google Play 商店標籤。

---

## 1. 多國商店基本資訊（9 語系 Store Listings ＋ 2 組國家自訂商店頁）

### 1.0 9 語系總覽與素材對應表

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

**建議 Google Play 商店標籤（Play Console 最多勾選 5 個預設標籤）**：
- `工具（Tools）`、`生產力（Productivity）`、`個人化（Personalization）`、`語言（Languages）`、`安全性（Security）`（實際選項名稱依 Play Console 當下預設清單為準）。
- **ASO 關鍵字佈局**：於簡短說明／完整說明自然涵蓋「注音輸入法、拼音、雙拼、五筆畫、離線輸入法、隱私鍵盤、日文 12 鍵 Flick、韓文天地人／兩套式、越南文 Telex／VNI、泰文 Kedmanee、德文 QWERTZ、法文 AZERTY、手寫反查、離線語音、AES-256」。

> 每個 `store-assets/i18n/<slug>/`（共 9 組）與 `store-assets/custom/<slug>/`（共 2 組自訂商店頁）皆包含 `play-feature-graphic-1024x500.png`（`1024×500`）與 `01`–`07` 共 7 張 `1080×1920` 手機截圖；`zh-tw` 同步鏡像至 `store-assets/` 根目錄與 `web-site/screenshots/`，其餘 8 國核心語系截圖同步鏡像至 `web-site/screenshots/<slug>/`（`custom/` 僅供 Play Console 自訂商店頁上傳，不鏡像至官網）。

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
- **What's New（`v1.5.83`，500 字內）**：
  > • 修復鍵盤長按 5 語快選膠囊標籤未隨 19 國 App 介面在地化的問題，切換語系後即時同步。
  > • 越南文 VNI 補齊音系自動還原（避免 `covid19`、`room101` 等英數混打誤轉），並修復高棉／緬甸語懸空接合符與日文羅馬字多假名退格候選。
  > • 強化多語資源負向快取穩定性與低記憶體時自動釋放日文漢字詞庫記憶體（再次輸入自動重掛載）。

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
- **What's New（`v1.5.83`，500 字内）**：
  > • 修复键盘长按 5 语快捷胶囊标签未随 19 种应用界面语言本地化的问题，切换语言后实时同步。
  > • 越南语 VNI 补齐音系自动还原（避免 `covid19`、`room101` 等英数混输误转），并修复高棉／缅甸语悬空接合符与日语罗马字多假名退格候选。
  > • 强化多语资源负向缓存稳定性与低内存时自动释放日语汉字词库内存（再次输入自动重新挂载）。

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
- **What's New (`v1.5.83`, <= 500 chars)**:
  > • Localized the keyboard's long-press 5-language quick-pick capsule across all 19 App UI languages.
  > • Added phonology auto-restore for Vietnamese VNI (keeping tokens like `covid19` / `room101` intact), fixed Khmer/Myanmar dangling joiner marks, and fixed Japanese Romaji multi-kana backspace candidates.
  > • Hardened i18n asset fallback caching and added automatic Japanese Kanji dictionary memory trimming with lazy remounting.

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
- **What's New（`v1.5.83`、500 文字以内）**：
  > • 長押し5言語クイック切替カプセルの表示を全19言語のアプリUIに対応させ、切替時に即時反映されるよう修正。
  > • ベトナム語VNIの英数字自動復元を追加し、クメール語・ミャンマー語の結合記号残りや日本語ローマ字の複数仮名バックスペース候補を修正。
  > • 多言語パック読み込み失敗時の安定性と、省メモリ時の日本語漢字辞書メモリ解放（再入力時の自動再マウント）を強化。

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
- **What's New (`v1.5.83`, 500자 이내)**:
  > • 길게 누르는 5개 언어 빠른 선택 캡슐 라벨을 19개 앱 UI 언어에 맞춰 현지화하고 언어 전환 시 즉시 동기화했습니다.
  > • 베트남어 VNI 영숫자 자동 복원을 추가하고, 크메르어·미얀마어 결합 기호 잔류 및 일본어 로마자 복수 가나 백스페이스 후보를 수정했습니다.
  > • 다국어 리소스 폴백 캐시 안정성과 메모리 부족 시 일본어 한자 사전 자동 해제(재입력 시 지연 재마운트)를 강화했습니다.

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
- **What's New (`v1.5.83`, ≤ 500 ký tự)**:
  > • Bản địa hóa nhãn thanh chọn nhanh 5 ngôn ngữ khi nhấn giữ theo đầy đủ 19 ngôn ngữ giao diện ứng dụng.
  > • Bổ sung tự động khôi phục từ tiếng Anh/số cho kiểu gõ VNI (`covid19`, `room101`), sửa ký tự nối thừa tiếng Khmer/Myanmar và gợi ý khi xóa ngược Romaji nhiều kana.
  > • Tăng cường ổn định bộ đệm gói ngôn ngữ và tự giải phóng bộ nhớ từ điển Kanji khi thiết bị thiếu RAM.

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
- **What's New (`v1.5.83`, ไม่เกิน 500 ตัวอักษร)**:
  > • แปลป้ายแคปซูลสลับด่วน 5 ภาษาเมื่อกดค้างให้ตรงกับภาษา UI ทั้ง 19 ภาษาและอัปเดตทันทีเมื่อเปลี่ยนภาษา
  > • เพิ่มการคืนค่าคำอังกฤษ/ตัวเลขอัตโนมัติสำหรับเวียดนาม VNI พร้อมแก้เครื่องหมายเชื่อมค้างของภาษาเขมร/เมียนมา และคำแนะนำเมื่อลบย้อนกลับ Romaji หลายคานะ
  > • เสริมความเสถียรของแคชภาษาและคืนหน่วยความจำพจนานุกรมคันจิอัตโนมัติเมื่อเครื่องหน่วยความจำต่ำ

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
- **What's New (`v1.5.83`, ≤ 500 Zeichen)**:
  > • Lokalisierung der 5-Sprachen-Schnellkapsel (langer Druck) für alle 19 App-UI-Sprachen mit sofortiger Aktualisierung beim Sprachwechsel.
  > • Automatische alphanumerische Wiederherstellung für Vietnamesisch VNI (`covid19`, `room101`), Korrektur isolierter Khmer-/Birmanisch-Zeichen sowie Romaji-Rücktaste für mehrere Kana.
  > • Stabilerer i18n-Fallback-Cache und automatische Speicherfreigabe des Kanji-Wörterbuchs bei geringem RAM.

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
- **What's New (`v1.5.83`, ≤ 500 caractères)** :
  > • Localisation de la capsule rapide 5 langues (appui long) dans les 19 langues d'interface de l'application.
  > • Ajout de la restauration automatique alphanumérique pour le vietnamien VNI (`covid19`, `room101`), correction des marques khmères/birmanes isolées et du retour arrière Romaji multi-kana.
  > • Stabilisation du cache i18n et libération automatique de la mémoire du dictionnaire Kanji sous pression mémoire.

---

### 1.10 自訂商店資訊（Custom Store Listings — 依國家／地區分流）

Play Console → **商店發布 → 自訂商店資訊** 可依「國家／地區」覆寫主要商店頁。以下列出建議建立的 2 組國家分流規則與對應圖包（`store-assets/custom/<slug>/` 不鏡像至官網）：

| 規則類型 | Play Console 目標國家／語系 | 預設圖包路徑 | 主打賣點 |
| :--- | :--- | :--- | :--- |
| **主要商店資訊** | 全球未匹配國家（9 語系：`zh-TW`, `zh-CN`, `en-US`, `ja-JP`, `ko-KR`, `vi`, `th`, `de-DE`, `fr-FR`） | `store-assets/i18n/<slug>/` | 各語系原生主鍵盤＋離線隱私＋AES-256 |
| **自訂商店頁 #1（`sea-en`）** | 新加坡（SG）、馬來西亞（MY）、菲律賓（PH） | `store-assets/custom/sea-en/` | 英文／中文（拼音・五筆畫）／馬來／印尼／菲律賓多語離線秒切 |
| **自訂商店頁 #2（`hk-mo`）** | 香港（HK）、澳門（MO）（亦可直接上傳為主要商店資訊之 `zh-HK`） | `store-assets/custom/hk-mo/` | 2.9 萬字五筆畫＋全螢幕草書手寫＋離線粵語語音（Qwen3-ASR）＋繁簡互轉 |

#### 1.10.1 東南亞英語多語市場（`sea-en` — SG / MY / PH）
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
- **What's New (`v1.5.83`, ≤ 500 chars)**:
  > • Localized the keyboard's long-press 5-language quick-pick capsule across all 19 App UI languages.
  > • Added phonology auto-restore for Vietnamese VNI (keeping tokens like `covid19` / `room101` intact), fixed Khmer/Myanmar dangling joiner marks, and fixed Japanese Romaji multi-kana backspace candidates.
  > • Hardened i18n asset fallback caching and added automatic Japanese Kanji dictionary memory trimming with lazy remounting.
- **Play Console 多語防回退提醒**：建立 `sea-en` 自訂商店頁時，**務必同步在該自訂頁內新增 `zh-CN`（沿用 §1.2 ＋ `store-assets/i18n/zh-cn/`）與 `zh-TW`（沿用 §1.1 ＋ `store-assets/i18n/zh-tw/`）翻譯**，避免新加坡／馬來西亞的中文介面用戶回退看到英文預設頁。

#### 1.10.2 香港／澳門繁體市場（`hk-mo` — HK / MO 或主要商店資訊 `zh-HK`）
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
- **What's New（`v1.5.83`，500 字內）**：
  > • 修復鍵盤長按 5 語快選膠囊標籤未隨 19 國 App 介面在地化的問題，切換語系後即時同步。
  > • 越南文 VNI 補齊音系自動還原（避免 `covid19`、`room101` 等英數混打誤轉），並修復高棉／緬甸語懸空接合符與日文羅馬字多假名退格候選。
  > • 強化多語資源負向快取穩定性與低記憶體時自動釋放日文漢字詞庫記憶體（再次輸入自動重掛載）。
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
& "C:\Users\Luke\AppData\Local\Programs\gradle-9.9.4\bin\gradle.bat" :app:bundleRelease :app:verifyReleaseIsolation
```
