# 鍵盤漫遊（Keyboard-Wander）Cloudflare Workers + R2 + D1 零月租部署指南

> **App 專用網域（獨立子網域，不影響 `www.kiliancraft.com` 公司官網）**：`keyboardwander.kiliancraft.com`
> **更新清單／R2 下載**：`https://keyboardwander.kiliancraft.com/manifest.json`（單層子網域直接支援免費 Cloudflare Universal SSL）
> **單人管理後台**：`keyboardwander-admin.kiliancraft.com`（前掛 Cloudflare Zero Trust）
> **客服信箱**：`keyboardwander@kiliancraft.com`（Cloudflare Email Routing 免費轉寄）

---

## 1. 前置條件
1. 確認公司網域 `kiliancraft.com` 託管至 Cloudflare DNS（`www.kiliancraft.com` 與根網域維持公司介紹頁面，完全不受影響）。
2. 安裝 Node.js `22.19+`（`wrangler ^4` 需求）並登入 Wrangler：
   ```bash
   cd admin-console
   npx wrangler login
   ```

---

## 2. 建立 D1 資料庫與 R2 儲存桶

```bash
# 1. 建立 D1 資料庫（記下輸出的 database_id，填入 wrangler.toml）
npx wrangler d1 create keyboardwander-zero-pii-ops

# 2. 匯入／遷移零個資資料表（含聯絡表單、下載統計、診斷工單、許願名單與像素目錄）
#    ⚠️ 若線上 D1 已有重複的 ios_wishlist.contact_label，請先去重再建立 idx_ios_wishlist_contact_lower UNIQUE 索引！
npx wrangler d1 execute keyboardwander-zero-pii-ops --remote --file=./schema.sql

# 3. 建立 R2 免費免流量費儲存桶（放 manifest.json 與模型鏡像包）
npx wrangler r2 bucket create keyboardwander-packs

# 4. 設定單人後台高強度 Bearer Token（請用隨機 32+ 字元密碼）
npx wrangler secret put ADMIN_API_TOKEN
```

---

## 3. 部署官網 ＋ 後端 Worker（單一指令全包）

```bash
# 部署 Worker（同時託管 ../web-site 官網靜態頁 + /api/contact + /api/debug-report + /manifest.json + /packs/* + /api/admin/*）
npx wrangler deploy
```

### 綁定專用子網域（Cloudflare Dashboard → Workers & Pages → `keyboardwander-ops-worker` → Settings → Domains & Routes）
**僅綁定本 App 專用單層子網域**（切勿綁定 `kiliancraft.com` 或 `www.kiliancraft.com`）：
1. `keyboardwander.kiliancraft.com`（同時提供官網靜態頁、聯絡表單、`/manifest.json` 與 `/packs/*`，且自動享有 Cloudflare 免費 Universal SSL 憑證）

---

## 4. 部署單人管理後台（Cloudflare Pages ＋ Zero Trust 門鎖）

```bash
# 將 admin-console/public 部署至 Cloudflare Pages
npx wrangler pages deploy ./public --project-name=keyboardwander-admin
```

1. 於 Cloudflare Pages 專案 `keyboardwander-admin` 綁定自訂網域 **`keyboardwander-admin.kiliancraft.com`**。
2. 前往 **Cloudflare Zero Trust → Access → Applications → Add an application → Self-hosted**：
   - Application domain：`keyboardwander-admin.kiliancraft.com`
   - Policy：僅允許你自己的 Email（One-time PIN 驗證）。
3. 打開 `https://keyboardwander-admin.kiliancraft.com`（通過 Cloudflare Zero Trust 身分驗證後即可管理聯絡我們收件匣、匿名下載數、診斷單、iOS 許願名單與像素目錄；如需透過外部工具直呼 `/api/admin/*`，再使用 `wrangler secret put` 設定的 Bearer Token，切勿將 Token 寫入 URL 或本機文件）。
4. 若為全新部署 `admin-console` 且需使用像素動畫工作室「同步預設／重設」本地檔案，請將 `shared/pixel-board/packs/safe-v1.kwpixel.json` 複製至 `admin-console/public/packs/`（已設 `.gitignore`，不會進入公開 Git；未放置時會自動退回 D1 既有安全項目）。

---

## 5. 離線產生抗量子根金鑰並發佈第一版 `manifest.json`

```bash
# 於本機離線目錄產生 Ed25519 + NIST FIPS 204 ML-DSA-65 金鑰對（私鑰絕不上傳雲端或 Git！）
/tmp/keyboard_wander_core_host/fk_signer keygen ~/keyboardwander-root-keys

# 將 ed25519.pk (32B) 與 mldsa65.pk (1952B) 的 Base64 填入：
# android-app/app-settings/src/main/java/com/keyboardwander/settings/ManifestUpdater.kt
#   PINNED_ED25519_PK_B64 / PINNED_MLDSA65_PK_B64

# 簽署清單草稿並於後台「抗量子清單發佈」貼上發佈至 R2：
/tmp/keyboard_wander_core_host/fk_signer sign manifest_payload.json ~/keyboardwander-root-keys/ed25519.sk ~/keyboardwander-root-keys/mldsa65.sk manifest_signed.json
```

---

## 6. 免費設定 `keyboardwander@kiliancraft.com` 客服信箱
前往 Cloudflare Dashboard → `kiliancraft.com` → **Email → Email Routing**：
- 啟用 Email Routing → 建立 Custom Address `keyboardwander@kiliancraft.com` → 轉寄到你的個人或公司信箱即可免費收客服信（日後其他 App 也可各自設定專屬子網域與收件地址）。
