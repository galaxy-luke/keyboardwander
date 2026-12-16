# Keyboard-Wander 后期维运后台、512-bit 极速杂凑 + NIST 抗量子双签章云更新与 Hotfix/Debug 规格书（v2.1）

> **核心设计目标**：让品牌维护者**一个人就能低成本（近乎零月租）、高效率地长期营运**——随时发公告、推送新语言包与词库热修（Hotfixes）、实时查看各资源包下载量、快速定位线上 Bug；同时严格守住 **“键盘本体零联网、绝不触碰用户个资、升级 512-bit 极速长效杂凑（`BLAKE3` + `SHA-512`）并联 `Ed25519 + NIST ML-DSA-65 (FIPS 204)` 抗量子双重数字签章、100% 符合 Apple / Google 商店热更新规范”** 的最高安全底线。

---

## 1. 极简高可用维运总架构（GitHub Releases + 无服务器轻量管理后台）

无需购买昂贵且需专人打补丁的传统云服务器（VPS），推荐采用 **GitHub 官方仓库 + Cloudflare Pages / Workers + R2（免费额度即可支撑数十万用户）** 的免运维组合：

```mermaid
flowchart LR
    subgraph ADMIN["维护者单人维运后台 (Web Admin Console)"]
        UI["可视化管理面板<br/>(发公告 / 推语言包 / Hotfix开关 / 看下载数 / 查Bug单)"]
        SIGNER["本地离线签名器<br/>(自动算 SHA-256 + Ed25519 私钥签发清单)"]
        UI --> SIGNER
    end

    subgraph CLOUD["免运维云端分发与匿名统计层 (零个资存储)"]
        MANIFEST["全球边缘静态清单: manifest.json<br/>(公告 / 最新版本 / 语言包目录 / 配置热修补丁)"]
        GH["主下载源: GitHub Releases<br/>(公开透明、自带官方下载计数 API)"]
        R2["加速镜像源: Cloudflare R2 CDN<br/>(免出口流量费、防部分地区连 GitHub 慢)"]
        COUNTER["匿名统计与诊断网关 (Cloudflare Worker + D1)<br/>(仅记录包下载次数 +1 & 接收用户主动提交的脱敏崩溃栈)"]
    end

    subgraph CLIENT["用户手机端 (仅主 App 设定中心联网，键盘本体 0 联网)"]
        UPDATER["更新检查与公告提醒器"]
        VERIFIER["安全核验卡片<br/>(展示安全来源网址 + SHA-256 杂凑值供用户查看比对 + 自动双验)"]
        DEBUGGER["透明脱敏诊断器<br/>(崩溃栈明文给用户过目确认后一键回报)"]
    end

    SIGNER -->|"一键发布"| MANIFEST
    SIGNER -->|"上传包文件"| GH
    GH -.->|"自动同步镜像"| R2
    CLIENT -->|"每日低频拉取静态 JSON"| MANIFEST
    CLIENT -->|"用户自主点击下载"| GH
    CLIENT -->|"备选高速源"| R2
    VERIFIER -->|"校验通过"| CLIENT
    GH -->|"汇总下载量"| COUNTER
    R2 -->|"汇总下载量"| COUNTER
    DEBUGGER -->|"用户手动授权发送"| COUNTER
    COUNTER -->|"图表展示"| UI
```

---

## 2. 语言包/模型包云端更新提醒与 SHA-256 透明杂凑核验机制

### 2.1 用户自主更新与透明安全验证交互流程
1. **温和更新提醒（绝不后台偷跑流量强行安装）**：
   * 主 App 设定中心打开时（或系统每日 1 次极低功耗后台拉取几 KB 的静态 `manifest.json`），比对本地已安装的语言包、词库补丁或离线 Whisper 模型版本号。
   * 发现新版时，在主 App「语言与模型中心」亮起 **`🆕 有可用更新`** 提示徽章（重要安全修复可选发一条温和本地通知），**100% 由用户自主点击下载**。
2. **下载前/下载后“安全来源与 SHA-256 杂凑比对”透明卡片**：
   每个下载包在用户点击详情或下载时，界面清晰展示**四重安全凭证**：
   * **🛡️ 来源状态徽标**：`✅ 官方数字签名已认证（Official Verified Source）`
   * **🌐 公开来源网址（可点击在浏览器查看原始发布页）**：
     例如 `https://github.com/<你的官方账号>/keyboardwander-packs/releases/download/v1.2.0/zh-hant-tw.langpack`（同时提供 `[切换 Cloudflare 高速镜像源]` 选项，两者文件与 SHA-256 完全一致）。
   * **🔑 官方预期 SHA-256 杂凑值**：完整展示 64 位十六进制字串，并附带 **`[一键复制 SHA-256]`** 按钮，方便极客玩家导出文件自己用命令行 `sha256sum` / `certutil` 独立比对。
   * **⚙️ 客户端本地自动杂凑比对结果**：
     下载落盘至临时隔离区后，App 本地实时计算该文件的实际 SHA-256，并在界面动态打钩显示：
     > `预期 SHA-256: e3b0c44298fc1c149afbf4c8996fb924...`
     > `实测 SHA-256: e3b0c44298fc1c149afbf4c8996fb924...` $\rightarrow$ **`[✓ 杂凑比对 100% 吻合，文件完整未被篡改]`**

### 2.2 防黑客连环篡改与战未来十年的双保险（512-bit `BLAKE3 / SHA-512` + `Ed25519 + ML-DSA-65` 抗量子混合双签章）
* **杂凑算法全面升级（更快且十年不过期）**：
  摒弃纯依赖 256-bit 旧标准，客户端同时支持极速 **`BLAKE3`（Apache-2.0/CC0，SIMD 多核加速比 SHA-256 快 4–8 倍，200MB 语音包校验仅需 ~0.05 秒）** 与 64 位处理器硬件加速的 **`SHA-512`（512 位元国际银行级标准，供用户在电脑端用系统自带指令轻松比对）**。
* **抗量子双重混合签章（Hybrid Post-Quantum Signature）**：
  如果只放一个 `manifest.json` 在云空间里，万一云空间被攻破，黑客可能同时替换下载包和 JSON 里的杂凑文字。因此 App 原生 C++/Rust 代码中写死两把官方只读公钥：**传统 `libsodium Ed25519` 公钥** ＋ **美国 NIST FIPS 204 法定抗量子标准 `liboqs ML-DSA-65`（MIT 授权）公钥**。客户端必须**同时验过“传统印章有效 ＋ 抗量子印章有效（耗时 < 1ms）” ＋ “512-bit 杂凑完全吻合”**才允许挂载，哪怕大型量子计算机问世或云空间被黑，也 **100% 无法伪造你的官方语言包**！
* **原子化安全替换与一键回滚**：新语言包双签核验通过后采用原子目录切换挂载，并自动保留上一个旧版包 7 天；若新版出现任何水土不服，用户点 `[回退上一版本]` 即可 1 秒无损恢复。

---

## 3. 云端更新清单（`manifest.json`）标准数据结构

整个云端提醒、公告、语言包分发与配置热修，全部浓缩在一份极易维护的静态 JSON 清单中：

```json
{
  "manifest_version": 2026121201,
  "published_at": "2026-12-12T16:50:00Z",
  "app_release": {
    "ios_latest": "1.1.0",
    "ios_min_recommended": "1.0.0",
    "android_latest": "1.1.0",
    "android_min_recommended": "1.0.0",
    "store_urls": {
      "ios": "https://apps.apple.com/app/idXXXXXXXXX",
      "android": "https://play.google.com/store/apps/details?id=com.keyboardwander.ime"
    }
  },
  "announcements": [
    {
      "id": "ann-2026-12-01",
      "level": "info",
      "target_platforms": ["ios", "android"],
      "title_zh_hant": "🎉 台灣常用新詞庫 v1.2 與日語擴充包已開放下載！",
      "title_zh_hans": "🎉 常用新词库 v1.2 与日语扩充包已开放下载！",
      "body_zh_hant": "本次更新補充了 3,200 組最新科技與生活詞彙，歡迎至語言包中心自主檢驗 SHA-256 下載更新。",
      "action_url": "https://github.com/keyboardwander/keyboardwander-packs/releases/tag/v1.2.0",
      "expires_at": "2027-01-15T00:00:00Z"
    }
  ],
  "hotfix_config": {
    "hotfix_id": "hf-20261212-a",
    "disable_ane_on_ios_models": [],
    "disable_vulkan_on_android_socs": ["Exynos9820"],
    "lexicon_quick_patch": {
      "url": "https://github.com/keyboardwander/keyboardwander-packs/releases/download/hf-a/zh_quickfix.dictpatch",
      "size_bytes": 18432,
      "sha256": "8f434346648f6b96df89dda901c5176b10a6d83961dd3c1ac88b59b2dc327aa4"
    }
  },
  "packages": [
    {
      "pack_id": "lang-zh-hant-bopomofo",
      "category": "language_pack",
      "version": "1.2.0",
      "name_zh_hant": "繁體中文（台灣注音核心詞庫）",
      "size_bytes": 15728640,
      "sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      "sources": [
        {
          "label": "GitHub 官方開源倉庫 (推薦核驗)",
          "repo_page": "https://github.com/keyboardwander/keyboardwander-packs/releases/tag/v1.2.0",
          "download_url": "https://github.com/keyboardwander/keyboardwander-packs/releases/download/v1.2.0/zh-hant-bopomofo-1.2.0.langpack"
        },
        {
          "label": "Cloudflare 官方全球高速鏡像",
          "repo_page": "https://github.com/keyboardwander/keyboardwander-packs/releases/tag/v1.2.0",
          "download_url": "https://cdn.keyboardwander.com/packs/v1.2.0/zh-hant-bopomofo-1.2.0.langpack"
        }
      ],
      "changelog": "新增 3,200 筆科技中英混輸詞條，修正 15 處破音字排序。"
    }
  ],
  "signature_ed25519": "BASE64_ENCODED_ADMIN_PRIVATE_KEY_SIGNATURE_OVER_CANONICAL_JSON"
}
```

---

## 4. 方便你一人管理的维运后台（Admin Console）四大核心功能

为你规划一个极轻量、零运维负担的 Web 管理后台（基于 Cloudflare Pages + Workers + D1 SQLite 数据库免费构建，仅限管理员账号 + 两步验证登录）：

### 4.1 📊 零个资下载数与版本分布看板（Download Analytics）
* **怎么统计下载数且 100% 不碰用户个资？**
  1. **GitHub 官方下载数自动同步**：后台每小时调用一次 GitHub 公开 API（`GET /repos/{owner}/{repo}/releases`），直接拉取每个 `.langpack` 和离线 Whisper 模型包在 GitHub 上的官方精确 `download_count`。
  2. **CDN 镜像匿名计数**：当用户点击 Cloudflare 镜像源下载时，Worker 边缘节点仅在数据库中对 `pack_id + version + 当日日期` 执行原子 `+1` 累加（**严禁记录下载者的 IP 地址、User-Agent 指纹或任何设备唯一标识符！**）。
* **后台直观图表**：一眼看到“总下载次数”、“今日新增下载”、“最受欢迎的语言包/语音模型排行（如注音包 vs 拼音包 vs Whisper Small 包）”，方便你决定下一阶段重点投入优化哪个语种！

### 4.2 📢 公告与新版本提醒发布台（Announcement Center）
* 网页表单直接填写公告标题、内容、目标平台（仅 iOS / 仅 Android / 全平台）、紧急程度（普通提示点 / 重要置顶横幅）与自动过期时间。
* 支持设定**“App 新版本升级引导”**：当你在 App Store / Google Play 上架了修好底层 Bug 的新版 App 后，在后台把 `latest_version` 改为新版本号，旧版用户打开设定中心时就会收到友善的“发现新版本，建议前往商店更新”提示卡片。

### 4.3 ⚡ 合规秒级热修中心（Data & Config Hotfixes — 严守苹果 2.5.2 红线）

> [!CAUTION]
> **App Store 热更新生死线（Apple Guideline 2.5.2 & Google Play 动态代码规范）：**
> 苹果与 Google **绝对禁止** App 从云端下载可执行代码（如 `.so`、`.dylib`、动态脚本）来修改程序逻辑，一旦违规直接下架封号！
> 因此，我们的 Hotfix 架构严格限定为 **100% 合法免审核的「纯声明式数据与开关热修（Declarative Data & Feature-Flag Hotfixes）」**：

| 线上突发问题类型 | 免发版秒级 Hotfix 解决手段（100% 合规过审） |
| :--- | :--- |
| **词库打错字 / 缺热门新词 / 繁简转错词** | 后台一键上传几 KB 的 `.dictpatch` 纯文本/二进制词表修正包（带 SHA-256 校验），用户端更新后秒级覆盖修正错词，不用等商店审核！ |
| **键盘某个按键位置偏窄容易误触** | 键盘布局采用纯声明式 `.json` 坐标描述文件，后台推送新版布局 JSON 即可热调热区半径。 |
| **某款特定手机型号开启硬件语音加速会闪退** | 后台在 `hotfix_config` 中将该芯片型号加入降级名单（Kill-Switch 熔断开关），客户端拉取配置后自动为该机型切回超稳的 CPU 兼容模式，瞬间止血！ |
| **原生 Swift/Kotlin/C++ 代码逻辑级 Bug** | 推送重要公告提醒 + 申请 Apple 加急审核（Expedited Review）发布小版本补丁。 |

### 4.4 🐞 100% 透明不碰隐私的 Debug 排错收集箱（Transparent Opt-in Diagnostics）
为了让你后期好 Debug，同时绝对不违反“不收集个资、键盘不后台联网”的原则：
1. **绝不后台静默自动上传日志**：键盘不绑任何第三方黑盒监控 SDK。
2. **本地环状纯技术崩溃记录**：若发生闪退或引擎异常，本地仅记录**纯技术元数据**（App 版本、词库版本、OS 系统版本、手机型号、内存占用峰值 MB、C++/Swift/Kotlin 纯函数行号崩溃堆栈——**架构层物理隔离，日志器根本拿不到任何用户的打字文本、词库或语音！**）。
3. **用户肉眼过目后一键回报**：用户在主 App 设定页点 `[🛠️ 回报 Bug / 提交诊断信息]` 时，**界面先把即将发送的整段 JSON 技术信息完完整整显示在屏幕上给用户自己检查**（用户亲眼看到里面只有手机型号和代码行号，没有任何聊天隐私），用户点击确认后才加密发送到你的维运后台工单列表（或一键打开预填好的 GitHub Issue），让你精准定位到哪一行代码出问题！
