# Keyboard-Wander Stage 0：跨平台核心骨架建立、四項硬性檢驗與 POCO F7 Pro 手機試打計畫

* **Author:** luke
* **Date:** 2026-12-13

## Overview

本方案定義 Keyboard-Wander 專案第一階段（Stage 0）的工程範圍、檢驗基準與手機試打策略。目標是在 POCO F7 Pro（12GB RAM、Snapdragon 8 Gen 3、Android 15 / HyperOS）上交付一套**可直接延續至 Stage 1（Android 正式上架）與 Stage 2（iOS `< 40MB` 鍵盤擴充）的正式跨平台核心骨架**，而非一次性拋棄原型；同時透過四項自動化檢驗關卡（PC 台灣口語準確率、單鍵延遲、RAM 峰值、`:ime` 零外部封包）與 LINE 日常試打，客觀決定是否投入後續雙平台開發。

7 位獨立 Goldfish 審查員（設計與資安、開源套件與授權、極簡反方 YAGNI、使用者與可理解性、實作就緒度、結構與演進相容、TRIZ 矛盾消除）同步審查了初版提案（`stage0_proposal.md`），識別出 4 項會導致 Stage 0 失敗或違背 `AGENTS.md` 的致命阻塞點（Blockers）與多項實作缺口，已去重彙整於下方分析。

---

## Analysis

### 1. 致命架構盲點：`:ime` 與 `:app-settings` 共用預設進程，且單靠 JVM 掃描擋不住原生連線

* **核心矛盾**：單一 Android APK 在 Stage 1 必須宣告 `INTERNET` 權限（供主程式下載模型與顯示 AdMob），但鍵盤本體 `:ime` 必須維持實體零外連與 `<= 40 MB` 記憶體隔離。
* **初版漏洞**：
  1. 初版只把 `:offline_ai` 拆進獨立進程，未替 `InputMethodService` 宣告 `android:process=":ime"`，導致鍵盤與 `:app-settings` 共用預設 Linux 進程。到了 Stage 1，AdMob 的 `MobileAdsInitProvider` 會在鍵盤啟動時自動載入 WebView（增加 60–150 MB 記憶體並外連），直接違反 `AGENTS.md`。
  2. 單掃 merged DEX 的 `java.net` 會誤報 `kotlin-stdlib`（`File.toURI()`），卻漏掉 `javax.net`、`SocketChannel` 與 C++ `.so` 內的原生 POSIX `socket()`/`connect()`。
* **化解方案（進程分段 ＋ 四層靜態/核心隔離）**：
  * Day 2 起強制三進程架構：主進程（`:app-settings`）、`android:process=":ime"`（鍵盤）、`android:process=":offline_ai"`（語音），並在 `Application.onCreate()` 依進程名稱分流初始化。
  * Gate 4 升級為四層防線：① APK Manifest 權限檢查（Stage 0 全包零 `INTERNET`，且設定 `android:allowBackup="false"` 與 `dataExtractionRules`）；② Gradle `:ime` 依賴圖守衛（禁止引入任何網路／廣告／內購／分析庫，且 `:ime` 不得依賴 `:app-settings` 或 `:offline_ai`）；③ 僅針對 `com.keyboardwander.ime.*` 自身類別做 bytecode 掃描，加上 `llvm-nm -u` / `readelf -Ws` 驗證 `libkeyboard_wander_core.so` 無任何 `socket`/`connect`/`getaddrinfo`/`SSL_*` 符號；④ Stage 1 於 `:ime` 釋出版的 `JNI_OnLoad` 加入 `seccomp-bpf` 過濾器，允許 Binder/logd 所需 `AF_UNIX`，直接以 `EPERM`/`EACCES` 阻斷 `AF_INET`/`AF_INET6`。
* **次要權衡**：新增獨立 `:ime` 進程會多出約 8–12 MB Zygote 共享乾淨頁，且設定變更需透過唯讀設定檔而非記憶體共享傳遞；`seccomp-bpf` 在除錯建置須停用以免擋住 JDWP 除錯器，並須在 HyperOS 實測確認 GPU/HAL 驅動不觸碰 `AF_INET`。

### 2. 開源套件上游現實落差：`LGPL-3.0` 授權地雷、執行期記憶體爆炸與 Windows 編譯斷裂

* **核心矛盾**：在 Windows 主機上快速完成跨平台 C++20 核心與高召回率首碼簡拼／中英拼寫容錯，同時把 `core-engine` 私有髒記憶體壓在 `<= 12 MB`（守住未來 iOS 40 MB `Jetsam` 生死線）且嚴守商業許可授權。
* **初版漏洞**：
  1. **`SymSpell` 授權與記憶體雙雷**：官方 `SymSpell` 是 C#（MIT），社群常見 C++ 移植（如 `SymSpellPlusPlus`）是 **`LGPL-3.0`**，不符合 `AGENTS.md` 允許清單；且標準 `std::unordered_map` 執行期建構 `maxEditDistance=2` 刪除表會耗掉 **25–100 MB 私有髒記憶體**。此外，預設英文詞頻檔 `frequency_dictionary_en_82_765.txt` 源自 Google Books Ngram（`CC BY 3.0`），需確實署名。
  2. **`McBopomofo` 上游結構**：無獨立 `McBopomofoCore` 庫（位於 `openvanilla/McBopomofo` 的 `Source/Engine/`），其 `MemoryMappedFile` 僅支援 POSIX `<sys/mman.h>`（Windows MinGW64 會編譯失敗）；且標準 `BopomofoSyllable` 遇連續聲母會**覆寫**而非分段，`ParselessPhraseDB` 亦無法直接前綴查詢 `ㄋㄕㄅㄕ`。
  3. **`OpenCC` 並非預設 `mmap`**：`MarisaDict::NewFromFile` 呼叫 `marisa::fread` 把詞典解序列到私有堆記憶體，且 NDK 交叉編譯會嘗試在 Windows 執行 ARM64 `opencc_dict` 而失敗；另需注意 `marisa-trie` `.ocd2` 相依 64-bit `MARISA_WORD_SIZE`。
  4. **Android 15 16KB 分頁與 Direct Boot**：未壓縮 APK 資源若未 `zipalign -P 16` 對齊會在 Android 15 `mmap` 報 `EINVAL`；若解壓至 `CE` 目錄則會讓 `directBootAware="true"` 在開機解鎖前崩潰。
* **化解方案（離線預編譯二進位包 ＋ 單一 POSIX 工具鏈）**：
  * 建立離線資料編譯管線（`lexicon-pipeline/`），一次產出帶 64-byte 對齊版本檔頭（`magic`、`format_version`、`min_abi_version`、`blake3_hash`）的唯讀 `.fkdict`：
    * **首碼簡拼索引**：從 `McBopomofo` MIT 語料預先編譯，以 5-bit 封裝每個注音首碼（含零聲母的介音與韻母，例如 `我要` = `ㄨㄧ`、`因為` = `ㄧㄨ`），4 字簽章塞進單一 `uint32_t`，指向預排名的 Top-16 詞彙，查詢 `O(log N)` 且零堆配置。
    * **扁平 `mmap` 英文容錯表**：以乾淨 MIT C++20 實作（約 200 行）讀取離線預編的 `maxEditDistance=1`（Top 30k–50k 詞）排序雜湊表，私有髒記憶體 `< 1 MB`。
    * **`OpenCC`**：僅在 64-bit 主機預編 `.ocd2`，NDK 端只編靜態 `libopencc`，並按需延遲載入或改接 `marisa::Trie::mmap`。
  * **固定 256 KB Per-Keystroke Scratch Arena**：每次按鍵的候選排序與轉換全在預配置記憶體池完成，消除堆碎片。
  * **工具鏈簡化**：以 50 行 `MappedFile`（或直接以 WSL2 Linux Clang／NDK `arm64-v8a` CLI 推上 POCO F7 Pro 跑 `/data/local/tmp/bench_tw_corpus`）消除雙工具鏈差異；先驗證本機 `javac -version` 是否為 AGP 8.x 要求的 **JDK 17**。靜態詞典直接透過 16KB 對齊未壓縮 APK `assets`（`AssetManager.openFd()`）或解壓至 `DE`（`createDeviceProtectedStorageContext()`）掛載。

### 3. 3 天工期物理極限 vs 「零免洗碼」與 LINE 可用底線

* **核心矛盾**：從尚未安裝 Android SDK/NDK 的 Windows 機器出發，同時要求「零免洗正式跨平台骨架」、「四項自動化關卡」、「注音簡拼＋中英混打容錯＋Gboard 手勢＋離線語音」，卻壓在 3 天內完成。
* **初版漏洞**：
  1. **工期失真**：7 位審查員中有 4 位獨立指出，原 Stage 0A 範圍從冷環境起步實務需 **40–55 工時（5–6 天）**；硬塞 3 天會倒逼 Day 1–2 寫出免洗程式碼，直接破壞「正式骨架」前提。
  2. **LINE 日常試打缺關鍵基礎件**：大千 41 鍵的數字排全被注音佔用，初版卻漏列 `?123`/標點子層、Enter/Send 動作鍵、退格長按連刪（需用 `deleteSurroundingTextInCodePoints` 避開 Emoji 代理對切斷）、英文 Shift 大寫切換、候選列橫向捲動/展開、Android 15 Edge-to-Edge `WindowInsets` 導覽列避讓、密碼框自動切 ASCII＋數字列＋`🔒` 鎖定徽章，以及 `onUpdateSelection` 游標跳轉重設。
  3. **互動狀態機未鎖定**：空白鍵在大千排列身兼四職（一聲、送出候選、英文空格、左右滑游標）；英文字母與首碼簡拼重疊（`bug`=`ㄖㄧㄕ`、`line`=`ㄠㄛㄙㄍ`、`ok`=`ㄟㄜ`）；退格左滑在無空格的中文句子裡沒有「詞」邊界定義與復原按鈕，誤刪風險高；左右邊緣鍵未設定 `setSystemGestureExclusionRects` 會被 HyperOS 返回手勢劫持。
  4. **過早抽象 vs 前瞻相容的拉鋸**：`egm-zoom-out` 指出在只有單一引擎（`McBopomofo`）時抽象 `ILanguageEngine` 與自創 `IUserDb`（而 Stage 1 `SQLCipher` 實際綁定 `rime::Db`）可能造成過度設計；但 `egm-design` 與 `egm-structural` 指出若 C ABI 沒先預留 `struct_size`、觸控歸一化座標 `(norm_x, norm_y)`、`set_armor_mode`、`attach/detach_user_db` 與 `trim_memory`，Stage 0B/1/2 會被迫改寫介面。
* **化解方案**：
  * **觸控與佈局雙向解耦**：採用宣告式 JSON 鍵盤佈局檔（供 Android Canvas 與未來 iOS UIKit 共用），參考 Apache-2.0 `FlorisBoard` / `AOSP LatinIME` 成熟觸控與 `InputConnection` 模式，並將關鍵指標事件與手勢狀態機下沉至 C++ `core-engine`（或保持極簡原生 `View` + `Canvas`，嚴禁在 `:ime` 使用 Jetpack Compose 以守住 40MB 上限）。
  * **介面折衷**：保留極簡版本化 C ABI（含 `struct_size`、`norm_x/norm_y`、`set_armor_mode`、`trim_memory` 與引擎持有 arena 回傳指標），內部在 Stage 0 先以具體 `KeyboardWanderEngine` 搭配記憶體內 `UserOverrideModel` / `IUserDb` 介面（具 `set_learning_frozen` 與 `mode = MEMORY | READONLY | READWRITE_ENCRYPTED`），等 Stage 1 引入 `librime` 時再提煉共同引擎層，由單一 `SQLCipher` 底座同時支撐兩者。
  * **正面面對工期二選一**（見下方待決策項）：要嘛 **把 Stage 0A 放寬為務實 5 天（不砍功能、不寫免洗碼）**，要嘛 **嚴守 3 天但把 Stage 0A 縮成最小垂直切片（先延後 `SymSpell` 中英混打糾錯、滑動手勢或進階 `Silero VAD` 到第 4–7 天）**。

### 4. 離線語音模型現實（`Zipformer` 簡體無標點）與 Android 15 / HyperOS 麥克風限制

* **核心矛盾**：在 POCO F7 Pro（Android 15 / HyperOS）上要做到跨進程隔離、低延遲起動、台灣繁體口語準確度，同時兼顧秒關麥克風橙點、零閒置 RAM 與防 HyperOS 殺進程。
* **初版漏洞**：
  1. **`Zipformer` 規格與輸出誤差**：標準 `zipformer-bilingual-zh-en-2023-02-20` int8 實為 **~190 MB**（僅 `small-2023-02-16` int8 約 85–95 MB），且原生僅輸出**大陸簡體、無標點、全大寫英文**，口音偏大陸語料。相比之下，MIT OpenAI `Whisper`（`base`/`small` int8，透過 `sherpa-onnx` 官方預編 Android AAR 直接驅動）加繁體提示詞即可原生輸出繁體中文與標點，更貼合台灣 LINE 語音核心價值。
  2. **Android 15 跨進程 FGS 限制**：從背景 `:ime` 直接拉起獨立進程 `:offline_ai` 的 `foregroundServiceType="microphone"`，在 API 35 容易觸發 `SecurityException` 或在 HyperOS 被靜默餵入**全零 PCM 靜音幀**；`InputMethodService` 也無法彈出 `RECORD_AUDIO` 權限框，且 `adb push` 到 `/data/local/tmp` 或 `/sdcard/` 有 SELinux 與竄改風險。
  3. **JVM 清零失效與 IPC 安全缺口**：Kotlin `ByteArray`/`String` 無法可靠覆寫清零；`:offline_ai` 若未設 `android:exported="false"` 與 `Binder.getCallingUid() == Process.myUid()` 會遭惡意 App 偷調麥克風。
* **化解方案**：
  * **官方預編 AAR**：只用 `sherpa-onnx` 官方 `arm64-v8a` Android AAR（絕不在 Windows NDK 從原始碼編譯 ONNX Runtime），同一個介面即可切換 `Zipformer`（加 `OpenCC s2twp` 轉台灣繁體＋`hotwords_file` 台灣詞加權）或 `Whisper`（MIT 繁體＋標點）。
  * **短命麥克風 FGS ＋ 閒置自毀釋放 ＋ 首音節環形緩衝**：停錄／VAD 靜默／進密碼框後 `< 50 ms` 立即釋放 `AudioRecord`、以原生 C++ `explicit_bzero` 清零堆外緩衝並 `stopForeground` 熄滅系統橙點（保護藍牙 A2DP 音質）；ONNX 模型僅於記憶體留駐 60–90 秒閒置 TTL，超時自動卸載並 `stopSelf()` 讓 `:offline_ai` RAM 歸零。冷啟動時先非同步錄入環形緩衝再餵入模型，避免吃掉第一個字。
  * **Android 15 / HyperOS 雙重保險**：Day 1 前 30 分鐘先測 POCO F7 Pro `adb install`（排除小米「透過 USB 安裝」鎖定）；`:app-settings` 負責 `RECORD_AUDIO` / `POST_NOTIFICATIONS` 權限跳板；Day 3 上午先做 15 分鐘 FGS 實測並附 500ms 全零 PCM 看門狗，若跨進程 FGS 遭 API 35/HyperOS 阻擋，立即切至預備方案（1px 透明跳板 Activity 合法拉起 FGS，或由前景 `:ime` 錄音透過 `SharedMemory` 零拷貝送入 `:offline_ai` 推論）；`:ime` 註冊 `IBinder.DeathRecipient` 確保崩潰重連不卡死。
  * **前瞻 AIDL 協定**：從第一天即定義支援 `PARTIAL | FINAL_REPLACE | POLISHED`、`raw_text`、`session_nonce`、`CMD_KILL_AUDIO_SESSION` 的版本化語音回呼，直通 Stage 0B `Whisper`、Stage 1 雙擎與 Stage 3 `Qwen2.5` 還原原話。

### 5. 四項檢驗關卡校準與本地零個資觀測基礎

* **Gate 1（PC 台灣口語測試集）**：鎖定 JSONL 格式並切分 **Dev / 盲測 Holdout**（防調參過擬合），收錄台灣破音字（垃圾、和、角色）與中英衝突案例；加一條迴歸門檻確保簡拼與英文容錯不拉低全碼注音首選率。
* **Gate 2（延遲）**：補齊總綱要求的**冷啟動 `<= 70 ms`**（除 PC 單鍵 p99 `<= 2 ms`、手機 JNI p99 `<= 5 ms` 外），並記錄語音首字延遲（TTFT）與即時率（RTF）。
* **Gate 3（記憶體防旗艦遮蔽）**：拆分兩條硬線——① `core-engine` C++ 私有髒頁峰值 `<= 10–12 MB`（以 `/proc/<pid>/smaps` 驗明詞典 `Private_Dirty: 0 kB`，直接預測 Stage 2 iOS 40MB 安全度）；② POCO F7 Pro `:ime` 以 250ms 輪詢記錄 `Private Dirty + SwapPss Dirty`、`VmHWM` 與 `Graphics` 分項（避免把 Android 15 ART/HWUI 20–28MB 基線與原生記憶體混談）；`:offline_ai` 按模型分級（Zipformer `<= 250 MB`、Whisper `<= 450 MB`，停錄逾時退出歸 `0 MB`）。
* **Gate 4（零外連與合規）**：上述四層靜態＋符號＋實機 UID 流量查核（並加上 BFU 重啟鎖屏打字、密碼框零學詞＋停錄自動化驗證、CI 授權紅名單守衛）。
* **零個資本地可觀測性**：在 `keyboard_wander_core.h` 暴露純數字 `keyboardwander_get_metrics()`，於 `:ime`／`:offline_ai` 加入 64 KB `DiagnosticsRingBuffer`（僅記時間戳、事件碼、延遲分佈與 `nonce`，零文字零音訊），並在 `:app-settings` 展示環境就緒清單與 `stage0_gate_report.json` 匯出，提前為 Stage 1 透明 Debug 報表鋪路。

### 6. Ideal Final Result（理想最終結果）

Stage 0 完成時，單一 C++20/POSIX 核心加上離線預編 `.fkdict` 在 PC 與 POCO F7 Pro 上以 `< 12 MB` 原生髒記憶體與 `< 5 ms` 延遲穩定通過盲測基準；Android 三進程架構讓 `:ime` 在編譯期、連結符號層與未來 Linux 核心層都無法外連，且於飛航模式下即可在 LINE 完成台灣注音（含首碼簡拼）、標點數字與離線繁體語音輸入——所有程式碼與協定原封不動延續至 Stage 1 與 Stage 2。

---

## Goals vs. Non-Goals

* **In-Scope Goals（Stage 0 範圍內）**:
  * 建立跨平台 C++20 `core-engine`（版本化 C ABI、離線預編 `.fkdict` 唯讀 `mmap` 管線、256 KB 固定 scratch arena、純數字指標輸出）。
  * 建立 Android 三進程正式骨架（`:app-settings` 主進程、`android:process=":ime"` 零網路鍵盤、`android:process=":offline_ai"` 獨立語音進程），含 `directBootAware="true"`、`allowBackup="false"`、密碼框裝甲態與 `🔒` 提示。
  * 實作 LINE 可日常試打之大千 41 鍵（含 `?123`/台灣常用標點子層、Enter/Send 動作鍵、退格長按連刪、候選列捲動、英文切換、Edge-to-Edge 避讓與邊緣手勢防衝突）。
  * 依優先順序驗證：台灣注音＋首碼簡拼（含零聲母）> 同盤中英混打容錯 > Gboard 滑動手勢（含安全死區與復原）＋ 透過官方預編 `sherpa-onnx` AAR 運作之離線語音。
  * 建立自動化四項檢驗關卡（盲測 Dev/Holdout 語料、冷啟動與單鍵 p99、分層 RAM 與 `smaps` 零髒頁、四層零外連查核）與 `stage0_gate_report.json`。
* **Out-of-Scope Non-Goals（明確排除，留待 Stage 1 / 2 / 3）**:
  * `librime` 拼音／雙拼引擎與 `SQLCipher` 磁碟加密（Stage 0 僅用記憶體內學習狀態，零明文落盤）。
  * `Google ML Kit` 離線手寫與疊寫。
  * 雲端下載中心、Cloudflare 單人後台、`BLAKE3 + ML-DSA-65` 更新驗簽（Stage 0 語音模型改以指令腳本透過 `adb push` + `run-as` 推入應用私有目錄）。
  * Google AdMob 廣告、IAP 小費罐、Emoji／顏文字面板、倚天／許氏／九宮格排列與 `Qwen2.5` 端側 AI 潤飾。
  * iOS 端 Xcode / Swift UIKit 編譯與上架（但 Stage 0 的 C ABI、16KB 對齊 `mmap` 與 `< 12 MB` 原生髒記憶體門檻直接為 Stage 2 iOS 鋪路）。

---

## Alternatives Weighed

1. **原初 3 天塞入全功能 Stage 0A（含 Windows SDK 冷安裝、完整 `SymSpell` 中英同盤、完整手勢與 `Silero VAD`）**
   * *未採納原因（Goldfish 實作就緒度與極簡反方審查）*：從零 SDK 環境出發實務需 5–6 天，硬壓 3 天必然犧牲正式骨架或 LINE 基本可用性（缺數字/標點/Enter/Edge-to-Edge），與「零免洗正式骨架」直接衝突。
2. **使用社群現成 C++ `SymSpellPlusPlus` 與執行期 `std::unordered_map` 建表**
   * *拒絕原因（開源授權與設計審查）*：`SymSpellPlusPlus` 為 `LGPL-3.0`，違反 `AGENTS.md` 商業許可清單；執行期 `unordered_map`（`maxEditDistance=2`）佔用 25–100 MB 私有髒記憶體，直接炸掉 12 MB 核心上限與未來 iOS 40 MB `Jetsam`。
3. **直接對 `McBopomofo` 原始 `data.txt` 執行前綴查詢做簡拼、或依賴 `OpenCC` 預設載入**
   * *拒絕原因（開源套件審查）*：`McBopomofo` `ParselessPhraseDB` 按完整帶連字號音節排序，查 `ㄋㄕㄅㄕ` 回傳空集合，且其 `BopomofoSyllable` 會覆寫連續聲母；`OpenCC` 預設 `marisa::fread` 會把字典載入私有堆，違反唯讀 `mmap` 原則。
4. **`:ime` 與 `:app-settings` 僅拆 Gradle 模組而不拆 OS 進程**
   * *拒絕原因（設計、TRIZ 與實作審查）*：兩者會共用預設 Linux 進程，Stage 1 AdMob `ContentProvider` 會直接汙染鍵盤進程的記憶體與網路隔離。
5. **在 Stage 0 以現場編譯 `sherpa-onnx` C++ 原始碼整合語音**
   * *拒絕原因（實作就緒度與開源套件審查）*：在 Windows NDK 編譯 ONNX Runtime 耗時且易斷裂，官方已有 Apache-2.0 預編 `arm64-v8a` Android AAR 可直接於 `:offline_ai` 使用。
6. **只用 `Zipformer` 裸輸出做為台灣 LINE 試打首發語音**
   * *拒絕原因（開源套件與極簡反方審查）*：`Zipformer` 預設輸出大陸簡體、無標點且標準版 int8 約 190 MB（非 70 MB），未接 `OpenCC (s2twp)` 或未改測 MIT `Whisper` 會導致台灣語音試打出現誤判性差評。
7. **Stage 0 即完整實作 `SQLCipher`、Cloudflare 後台或 Jetpack Compose 鍵盤 UI**
   * *拒絕原因（作者與極簡反方審查）*：`SQLCipher` 與後台非驗證打字與語音手感所需；Jetpack Compose 在 `:ime` 會額外拉高 ART/圖形記憶體，威脅 40 MB 上限。

---

## Key Decisions & Staging for Next Steps

以下核心決策已於腦力激盪階段正式定案，將直接作為下一步 `/egm-draft` 正式設計文件與實作計畫的輸入依據：

1. **決策 1 — 工期與切面定案（務實 5 天完整 Stage 0A ＋ 第 6–12 天 Stage 0B 日常試打）**：
   * 放棄強塞 3 天而犧牲正式骨架的做法；Stage 0A 定為 **5 天**，不砍核心功能也不寫免洗碼：
     * **Day 1**：補齊環境（Temurin JDK 17 供 AGP/Gradle 使用、Android Command-Line Tools SDK 35 + NDK r27 + `adb`，並在開工 30 分鐘內完成 POCO F7 Pro `adb install` 實測排除 HyperOS USB 限制）＋ 建立 `core-engine/`（版本化 C ABI `keyboard_wander_core.h`、於既有 **WSL2 Ubuntu** 直接以 POSIX Clang 編譯與跑 `smaps` 檢查，免維護 Windows MSVC 分支）＋ `lexicon-pipeline/` 離線預編 `.fkdict`（64-byte 版本檔頭）。
     * **Day 2**：完成首碼簡拼 5-bit 封裝 Top-16 `mmap` 索引（含零聲母 `我要`/`因為`）、乾淨 MIT C++20 扁平 `mmap` `SymSpell`（`maxEditDistance=1`，`< 1 MB` 私有髒頁）、256 KB per-keystroke scratch arena、64-bit 主機預編 `OpenCC` `.ocd2`（延遲載入），並通過 PC 端 Dev/Holdout 盲測（Gate 1）、單鍵 p99 `<= 2 ms`（Gate 2）與 `core-engine` 髒頁 `<= 12 MB`（Gate 3）。
     * **Day 3（內部可試打檢查點）**：建立 Android 三進程多模組骨架（主進程 `:app-settings`、`android:process=":ime"` 零網路鍵盤、`:core-ffi` NDK `arm64-v8a`），完成 LINE 日常可打之原生 Kotlin `View`/`Canvas` 大千 41 鍵（含 QWERTY 副鍵、`[中/En]` 切換＋Shift 大寫、`?123`/台灣常用標點子層、Enter/Send 動作鍵、退格長按連刪與 UTF-16 Emoji 保護、候選列捲動、Android 15 Edge-to-Edge 導覽列避讓、16KB 對齊 `zipalign -P 16` 詞典掛載）。
     * **Day 4**：補齊 Gboard 手勢（空白鍵左右滑移游標含死區與輸入態規則、退格鍵左滑整詞刪含高亮預覽與一鍵復原、邊緣 `setSystemGestureExclusionRects`）、`directBootAware="true"`、密碼框裝甲態（自動切 ASCII＋數字列＋`🔒` 徽章＋停學詞）與 `allowBackup="false"`，上 POCO F7 Pro 驗證 Gate 2/3/4（含四層零外連查核與 BFU 鎖屏打字測試）。
     * **Day 5**：建立 `android:process=":offline_ai"`（`exported="false"`、UID 校驗、官方預編 `sherpa-onnx` `arm64-v8a` AAR、版本化 AIDL 協定、短命麥克風 FGS `< 50 ms` 熄橙點＋60–90 秒閒置自毀歸 `0 MB`＋原生 C++ `explicit_bzero` PCM 清零＋`IBinder.DeathRecipient`＋500 ms 全零 PCM 看門狗，並預備 1px 跳板 Activity / 前景 `:ime` `SharedMemory` 備援），完成飛航模式 LINE 全關卡驗收並產出 `stage0_gate_report.json`，進入 **Stage 0B（第 6–12 天日常試打、2D 觸控座標容錯與 `Zipformer-small + OpenCC` 對照）**。
2. **決策 2 — Stage 0A 首發離線語音定案（MIT OpenAI `Whisper` 優先）**：
   * Stage 0A 透過官方預編 `sherpa-onnx` `arm64-v8a` Android AAR 優先掛載 **MIT OpenAI `Whisper`（`whisper-base` / `whisper-small` int8）**，搭配繁體中文提示詞直接產出台灣繁體與自動標點（透過 `adb push /data/local/tmp` + `run-as` 推入應用私有 `files/models/`，RAM 分級上限 `<= 450 MB`，閒置退出歸 `0 MB`）。
   * Stage 0B 再於**同一組版本化 AIDL 與 `sherpa-onnx` AAR** 掛載 `Zipformer-small-bilingual-zh-en-2023-02-16` int8（搭配 `OpenCC s2twp`＋台灣熱詞）對比即時跳字延遲與雙擎混合。
3. **決策 3 — 大千 41 鍵中英混打互動定案（雙軌並行候選 ＋ 顯式 `[中/En]` 切換）**：
   * 大千 41 鍵上標註 QWERTY 副鍵並於注音模式執行三軌並行評分（① `McBopomofo` 全碼注音 DAG、② 唯讀 `mmap` 首碼簡拼前綴表、③ 扁平 `mmap` `SymSpell` 英文容錯；全碼注音有完整合法讀音時壓抑 1-edit 英文猜測，但保留高頻精確英文於 Top-2/3 並附原字送出逃生口），同時提供顯式 `[中/En]` 切換鍵（含 Shift 大寫）應對長串英文、網址與密碼。
4. **決策 4 — 本機工具鏈事實與跨文件對齊**：
   * 實測本機狀態：`javac` 目前為 **JDK 27.0.1.1**（AGP 8.x 不相容，Day 1 需額外安裝可攜式 **Temurin JDK 17** 供 Gradle 使用）；**WSL2 Ubuntu 已就緒**，可直接作為 `core-engine` POSIX/Clang 編譯與 `/proc/self/smaps` 檢驗主環境。
   * 同步納入 64 KB 本地零個資 `DiagnosticsRingBuffer` 與純數字 `keyboardwander_get_metrics()` ABI；並排定於 Stage 1 啟動前修訂 `docs/01`–`03` 殘留的舊版 `SHA-256`／剪貼簿／單引擎描述，全面對齊 `AGENTS.md` 與 `MASTER-BLUEPRINT.md`。
