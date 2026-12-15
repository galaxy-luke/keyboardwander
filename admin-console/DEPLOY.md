# 鍵盤漫遊（Keyboard-Wander）Cloudflare Workers + R2 + D1 零月租部署指南

> **主網域**：`feng543-workshop.com`
> **更新／R2 下載**：`update.feng543-workshop.com`
> **單人管理後台**：`admin.feng543-workshop.com`（前掛 Cloudflare Zero Trust）
> **客服信箱**：`support@feng543-workshop.com`（Cloudflare Email Routing 免費轉寄）

---

## 1. 前置條件
1. 將 `feng543-workshop.com` 託管至 Cloudflare DNS。
2. 安裝 Node.js 20+ 並登入 Wrangler：
   ```bash
   cd admin-console
   npx wrangler login
   ```

---

## 2. 建立 D1 資料庫與 R2 儲存桶

```bash
# 1. 建立 D1 資料庫（記下輸出的 database_id，填入 wrangler.toml）
npx wrangler d1 create fengkey-zero-pii-ops

# 2. 匯入零個資資料表（含聯絡表單、下載統計、診斷工單）
npx wrangler d1 execute fengkey-zero-pii-ops --remote --file=./schema.sql

# 3. 建立 R2 免費免流量費儲存桶（放 manifest.json 與模型鏡像包）
npx wrangler r2 bucket create fengkey-packs

# 4. 設定單人後台高強度 Bearer Token（請用隨機 32+ 字元密碼）
npx wrangler secret put ADMIN_API_TOKEN
```

---

## 3. 部署官網 ＋ 後端 Worker（單一指令全包）

```bash
# 部署 Worker（同時託管 ../web-site 官網靜態頁 + /api/contact + /api/debug-report + /manifest.json + /packs/* + /api/admin/*）
npx wrangler deploy
```

### 綁定自訂網域（Cloudflare Dashboard → Workers & Pages → `fengkey-ops-worker` → Settings → Domains & Routes）
新增以下 Custom Domains（Cloudflare 會自動核發 HTTPS 憑證）：
1. `feng543-workshop.com`
2. `www.feng543-workshop.com`
3. `update.feng543-workshop.com`

---

## 4. 部署單人管理後台（Cloudflare Pages ＋ Zero Trust 門鎖）

```bash
# 將 admin-console/public 部署至 Cloudflare Pages
npx wrangler pages deploy ./public --project-name=fengkey-admin
```

1. 於 Cloudflare Pages 專案 `fengkey-admin` 綁定自訂網域 **`admin.feng543-workshop.com`**。
2. 前往 **Cloudflare Zero Trust → Access → Applications → Add an application → Self-hosted**：
   - Application domain：`admin.feng543-workshop.com`
   - Policy：僅允許你自己的 Email（One-time PIN 驗證）。
3. 打開 `https://admin.feng543-workshop.com`，於「Worker API 網域」填入 `https://update.feng543-workshop.com` 與剛剛設定的 `ADMIN_API_TOKEN`，即可管理聯絡我們收件匣、匿名下載數、診斷單與發佈抗量子簽章清單！

---

## 5. 離線產生抗量子根金鑰並發佈第一版 `manifest.json`

```bash
# 於本機離線目錄產生 Ed25519 + NIST FIPS 204 ML-DSA-65 金鑰對（私鑰絕不上傳雲端或 Git！）
/tmp/fengkey_core_host/fk_signer keygen ~/fengkey-root-keys

# 將 ed25519.pk (32B) 與 mldsa65.pk (1952B) 的 Base64 填入：
# android-app/app-settings/src/main/java/com/fengkey/settings/ManifestUpdater.kt
#   PINNED_ED25519_PK_B64 / PINNED_MLDSA65_PK_B64

# 簽署清單草稿並於後台「抗量子清單發佈」貼上發佈至 R2：
/tmp/fengkey_core_host/fk_signer sign manifest_payload.json ~/fengkey-root-keys/ed25519.sk ~/fengkey-root-keys/mldsa65.sk manifest_signed.json
```

---

## 6. 免費設定 `support@feng543-workshop.com` 客服信箱
前往 Cloudflare Dashboard → `feng543-workshop.com` → **Email → Email Routing**：
- 啟用 Email Routing → 建立 Custom Address `support@feng543-workshop.com` → 轉寄到你的個人 Gmail 即可免費收客服信。
