# 09 — 安裝後卡片式問答引導規格（Post-Install Onboarding Card Wizard）

## 1. 目標與設計原則
- **定位**：新安裝使用者完成「系統啟用鍵盤 ＋ 設為預設輸入法」後，以流暢、零壓力的卡片式問答引導完成 4 項最核心的個人化調校（按鍵感應檢測、主題色系、離線語音背景下載、鍵盤高度），並以原生愛心動畫收尾進入使用。
- **零打擾**：
  - 僅在首次完成啟用鍵盤後自動彈出 **1 次**（顯示當下立即以 `KeyboardWanderPrefs.updateAtomic` 持久化 `touchBiasPromptDismissed = true`，即使中途返回或被殺進程也不重複跳出，除非重新安裝）。
  - 入口卡第一選項即提供 **「我要立馬使用，回頭再自行檢驗」** 一鍵略過。
  - 基本設定頁頂部「快速啟用設定」列保留 **「新手引導」** 快捷按鈕，讓既有用戶與略過者隨時可重開體驗。
- **架構與資安憲法合規（AGENTS.md）**：
  - 全數實作於主容器 App 模組 `:app-settings`（加上 `:ipc-contract` 兩段純程式合成免版權音效），**零觸碰 `:ime`、零新增第三方依賴、零 WebView / Lottie、零個資／零網路遙測**。
  - 離線語音下載沿用既有 `SettingsDownloadCoordinator` + HTTPS + SHA-512 校驗流程，並明確告知使用者可於背景下載。

---

## 2. 狀態機與 6 張卡片流程（`OnboardingWizardStateMachine`）

```text
ENTRY（入口卡）
 ├─ [我要立馬使用，回頭再自行檢驗] ──► Dismiss（結束）
 └─ [逐一引導設定] ──► CALIBRATION（第 1 題）
        ├─ [是，立即檢測] ──► 開啟既有 1:1 全鍵盤智慧檢測 Dialog ──(onClosed)──► THEME（第 2 題）
        └─ [先跳過] ──────────────────────────────────────────────────────────► THEME（第 2 題）
               ├─ [是，挑選色系] ──► 原地展開 26 款即時換膚網格 ──(選好了，下一題)──► VOICE_MODEL（第 3 題）
               └─ [先用預設色] ────────────────────────────────────────────────────► VOICE_MODEL（第 3 題）
                      ├─ [中階 Zipformer-CTC ~350 MB（6 GB 以下推薦）] ──► 背景下載 ──► HEIGHT（第 4 題）
                      ├─ [旗艦 FireRedASR2-CTC ~740 MB（8 GB 以上推薦）] ─► 背景下載 ──► HEIGHT（第 4 題）
                      └─ [暫不下載] ─────────────────────────────────────────────────► HEIGHT（第 4 題）
                             ├─ [是，開啟真實鍵盤拖拉調整] ──► 直接呼叫既有真實鍵盤四邊拖拉模式（底部浮動精簡「繼續 →」列）──(完成)──► COMPLETE（愛心動畫）
                             └─ [維持標準高度] ────────────────────────────────────────────────────────────────────────► COMPLETE（愛心動畫）
                                    └─ [開始使用] ──► 結束精靈並聚焦試打框
```

---

## 3. 音效與愛心動畫設計
1. **純程式合成溫和音效**（`KeySoundSynthesizer` + `KeyFeedbackPlayer`）：
   - `synthesizeOnboardingTapWav()`：48 ms 柔和木琴單音（660 Hz），於按鈕點擊與換卡播放。
   - `synthesizeOnboardingCelebrateWav()`：320 ms 上升大三和弦叮咚（C5 → E5 → G5），於進入愛心完成卡播放。
   - 遵循系統響鈴模式（系統靜音／震動時自動不出聲），且卡片右上角附獨立靜音切換鈕；不影響 `:ime` 按鍵音設定。
2. **原生 Canvas 愛心動畫**（`OnboardingHeartView`）：
   - 純貝茲曲線愛心（零 Bitmap、零 `onDraw` 配置），以 `OvershootInterpolator` 彈跳登場後進入溫柔心跳脈動，周圍 8 顆主題色星光粒子向上綻放淡出；偵測系統停用動畫時自動降級為靜態愛心。

---

## 4. 驗證矩陣
- `:ipc-contract:testDebugUnitTest`：驗證 `synthesizeOnboardingTapWav()` 與 `synthesizeOnboardingCelebrateWav()` 產生合法 RIFF/WAVE 非靜音 PCM。
- `:app-settings:testDebugUnitTest`：新增 `OnboardingWizardStateMachineTest` 驗證所有分支（立即使用、逐一略過、檢測套用／取消接第 2 題、選色展開／確認、語音選擇與已安裝狀態、高度調整／略過、靜音切換、完成摘要文案）。
- `scripts/verify_repo_hygiene.py` 與 `:app:verifyReleaseIsolation`（Gate 4A/4B/4C1/4C2/4C3）。
