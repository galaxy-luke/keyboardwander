# Keyboard-Wander Android Design System (`DESIGN.md`)

> **Visual Direction**: Breeze Mint & Paper（海鹽薄荷）— 無重框細線、大留白、松石綠僅用於離線安全與啟用狀態。
> **Architectural Constitution**: `:ime` 維持純原生 Android `View` + `Canvas`（零 Compose、零網路庫、零每幀配置）；`:app-settings` 與 `:ime` 共用 `:ipc-contract` 內的 `ImeThemePalette` 語意色票。

---

## 1. Brand Identity & Iconography

- **Brand Name**: `Keyboard-Wander`
- **Primary App Icon (`ic_keyboardwander_logo.xml` / Adaptive Icon)**: 源自 `design-demos/dir-2.html` 的「雙鍵風形 F」— 圓角松石綠底（`#0D9488` / `#0F766E`）搭配雙層錯落懸浮鍵帽構成俐落幾何 `F`（主橫與豎 `#FFFFFF`、中層風翼 `#B2F0E8`）。
- **Alternate Reference Icon (`ic_keyboardwander_logo_bopomofo.xml`)**: 保留 `design-demos/dir-3.html` 的注音「`ㄈ × F`」幾何結構作為可選參考。
- **De-Emojification Rule**: 全面移除介面中充當功能圖示的 Emoji（`🔒`、`🎤`、`📋`、`⚠`、`🗑`、`👁`、`⚙`、`✍`、`🌐`、`✅`、`❌` 等），統一改用 `1.75dp`–`2dp` 圓角端點（`Cap.ROUND`, `Join.ROUND`）原生向量 `Path` / `VectorDrawable` 圖示，隨目前主題語意色動態著色。

---

## 2. Semantic Token Schema (`ImeThemePalette`)

Every theme in `ThemeCatalog` defines the following 26 fields (pure Kotlin `data class`, zero external dependencies):

| Field | Role |
| :--- | :--- |
| `id`, `displayName`, `category`, `isDark` | Theme metadata & grouping |
| `appBg`, `appSurface`, `appBorder` | Settings screen background, cards/elevated strips, 1dp hairline dividers |
| `appTextPrimary`, `appTextSecondary` | Settings headings/labels & helper descriptions |
| `imeBg`, `imeToolbarBg`, `imeCandidateBg` | Keyboard base plate, top utility toolbar, candidate strip background |
| `keyBg`, `keyPressedBg`, `keyShadow`, `fnKeyBg` | Standard keycap, pressed keycap, subtle 1dp bottom lip, functional keycap |
| `accentBg`, `accentText` | Primary CTA, Enter/Send action key, active toggle/badge fill & foreground |
| `keyMainText`, `keySubText`, `keyEnHintText` | Primary Zhuyin/Latin glyph, top-right secondary symbol, bottom-right mixed-EN hint |
| `candPrimaryBg`, `candPrimaryText` | Highlighted Top-1 candidate pill background & foreground |
| `warnBg`, `warnText` | Armor/sensitive lock badge, destructive confirm, and warning callouts |
| `keyCornerRadiusDp` | Keycap corner radius (`6.5f`–`9.0f` dp) |

**Theme Mode Persistence**: `KeyboardWanderPrefs.themeId` defaults to `"system_auto"` (resolves to `breeze_mint` in Light mode and `deep_mint` in Dark mode), or locks to any of the 22 explicit theme IDs below.

---

## 3. Built-in 22 Themes — Complete Hex Specification & Contrast Audit

All 22 themes are verified by automated unit tests (`KeyboardWanderIpcUnitTest`) to satisfy WCAG 2.1 AA contrast **≥ 4.5:1** across `keyMainText / keyBg`, `accentText / accentBg`, `appTextPrimary / appBg`, `appTextPrimary / appSurface`, `candPrimaryText / candPrimaryBg`, and `warnText / warnBg`.

### 3.1 基礎與系統預設（4 款）

| ID | 名稱 | Dark | `appBg` | `appSurface` | `appBorder` | `appTextPrimary` | `appTextSecondary` | `imeBg` | `imeToolbarBg` | `imeCandidateBg` | `keyBg` | `keyPressedBg` | `keyShadow` | `fnKeyBg` | `accentBg` | `accentText` | `keyMainText` | `keySubText` | `keyEnHintText` | `candPrimaryBg` | `candPrimaryText` | `warnBg` | `warnText` | Radius |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| `breeze_mint` | 海鹽薄荷 | No | `#F6FAF9` | `#FFFFFF` | `#E0ECE8` | `#12201E` | `#455D59` | `#E6F0ED` | `#F2F8F6` | `#FFFFFF` | `#FFFFFF` | `#D1EAE5` | `#C8DBD5` | `#D4E6E1` | `#0F766E` | `#FFFFFF` | `#12201E` | `#4A6560` | `#5B7A74` | `#DDF3EF` | `#0F5E57` | `#FEF3C7` | `#92400E` | 8.0 |
| `deep_mint` | 深海靜青 | Yes | `#0D1615` | `#132120` | `#1E3331` | `#ECF6F4` | `#86A6A1` | `#0A1211` | `#111D1C` | `#132120` | `#1A2B29` | `#24423E` | `#070D0C` | `#132220` | `#2DD4BF` | `#071917` | `#ECF6F4` | `#8FB3AD` | `#6F958F` | `#163834` | `#5EEAD4` | `#3B2314` | `#FCD34D` | 8.0 |
| `pure_white` | 純粹極白 | No | `#FFFFFF` | `#F7F8FA` | `#E5E7EB` | `#111827` | `#4B5563` | `#F1F3F5` | `#FAFAFB` | `#FFFFFF` | `#FFFFFF` | `#E5E7EB` | `#D1D5DB` | `#E4E7EC` | `#111827` | `#FFFFFF` | `#111827` | `#525866` | `#6B7280` | `#E5E7EB` | `#111827` | `#FEF2F2` | `#991B1B` | 7.5 |
| `oled_black` | OLED 純黑 | Yes | `#000000` | `#0B0E14` | `#1F2937` | `#F8FAFC` | `#94A3B8` | `#000000` | `#080B10` | `#0B0E14` | `#161B24` | `#263144` | `#000000` | `#10151D` | `#60A5FA` | `#061326` | `#F8FAFC` | `#94A3B8` | `#7487A0` | `#152842` | `#93C5FD` | `#3B1D1D` | `#FCA5A5` | 7.5 |

### 3.2 沉穩與成熟（4 款）

| ID | 名稱 | Dark | `appBg` | `appSurface` | `appBorder` | `appTextPrimary` | `appTextSecondary` | `imeBg` | `imeToolbarBg` | `imeCandidateBg` | `keyBg` | `keyPressedBg` | `keyShadow` | `fnKeyBg` | `accentBg` | `accentText` | `keyMainText` | `keySubText` | `keyEnHintText` | `candPrimaryBg` | `candPrimaryText` | `warnBg` | `warnText` | Radius |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| `slate_sky` | 晴空石鍵 | No | `#F5FAFC` | `#FFFFFF` | `#D9E8F0` | `#0C2233` | `#4B677A` | `#E6F0F5` | `#F0F7FA` | `#FFFFFF` | `#FFFFFF` | `#D4E8F5` | `#C1D6E2` | `#D5E5EE` | `#0369A1` | `#FFFFFF` | `#0C2233` | `#4B677A` | `#5C7A8E` | `#E0F2FE` | `#075985` | `#FEF3C7` | `#92400E` | 7.5 |
| `ceramic_cobalt` | 陶瓷鈷藍 | No | `#FAFAFA` | `#FFFFFF` | `#E2E8F0` | `#0F172A` | `#475569` | `#EDF0F5` | `#F6F8FB` | `#FFFFFF` | `#FFFFFF` | `#DBEAFE` | `#CBD5E1` | `#DCE3ED` | `#2563EB` | `#FFFFFF` | `#0F172A` | `#475569` | `#64748B` | `#EBF2FF` | `#1D4ED8` | `#FEF3C7` | `#92400E` | 7.5 |
| `espresso_leather` | 深焙胡桃 | Yes | `#16110E` | `#211A15` | `#382B23` | `#F5ECE4` | `#B8A394` | `#120E0B` | `#1B1511` | `#211A15` | `#2A211B` | `#3F3128` | `#0A0806` | `#201813` | `#D97706` | `#140B03` | `#F5ECE4` | `#BCA797` | `#9C8574` | `#3D2814` | `#FCD34D` | `#451A1A` | `#FCA5A5` | 7.5 |
| `midnight_navy` | 午夜藏青 | Yes | `#0B1320` | `#121E30` | `#22344F` | `#EDF2FA` | `#93A8C4` | `#080F1A` | `#101A2B` | `#121E30` | `#1A2940` | `#283E5F` | `#050A12` | `#142136` | `#38BDF8` | `#061826` | `#EDF2FA` | `#96ABC7` | `#778FAD` | `#163352` | `#7DD3FC` | `#3D2614` | `#FCD34D` | 7.5 |

### 3.3 禪風與護眼（3 款）

| ID | 名稱 | Dark | `appBg` | `appSurface` | `appBorder` | `appTextPrimary` | `appTextSecondary` | `imeBg` | `imeToolbarBg` | `imeCandidateBg` | `keyBg` | `keyPressedBg` | `keyShadow` | `fnKeyBg` | `accentBg` | `accentText` | `keyMainText` | `keySubText` | `keyEnHintText` | `candPrimaryBg` | `candPrimaryText` | `warnBg` | `warnText` | Radius |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| `warm_paper` | 柔白護眼 | No | `#F7F6F2` | `#FFFFFF` | `#E4E0D6` | `#1C1917` | `#57534E` | `#EAE7DF` | `#F3F1EB` | `#FAF9F5` | `#FFFFFF` | `#E6E2D8` | `#CFCAC0` | `#DDD8CE` | `#1D4ED8` | `#FFFFFF` | `#1C1917` | `#57534E` | `#706B65` | `#E8EEFC` | `#1E40AF` | `#FEF3C7` | `#92400E` | 8.0 |
| `kyoto_matcha` | 京都抹茶 | No | `#F4F7F2` | `#FBFDF9` | `#D7E2D2` | `#1B2619` | `#4E614A` | `#E3ECE0` | `#EEF4EC` | `#F9FCF8` | `#FCFDFB` | `#D4E4CF` | `#C1D2BC` | `#D3E0CE` | `#3F6212` | `#FFFFFF` | `#1B2619` | `#4E614A` | `#63785E` | `#E2F0D5` | `#365314` | `#FEF3C7` | `#92400E` | 8.5 |
| `sumi_stone` | 墨石枯山水 | Yes | `#161718` | `#202224` | `#33363A` | `#EAECEF` | `#9EA4AC` | `#121314` | `#1A1B1D` | `#202224` | `#292B2E` | `#3B3E42` | `#0B0C0D` | `#212326` | `#A8A29E` | `#141312` | `#EAECEF` | `#A1A7B0` | `#848A94` | `#34373B` | `#F5F5F4` | `#3E2918` | `#FCD34D` | 7.0 |

### 3.4 可愛與柔和（3 款）

| ID | 名稱 | Dark | `appBg` | `appSurface` | `appBorder` | `appTextPrimary` | `appTextSecondary` | `imeBg` | `imeToolbarBg` | `imeCandidateBg` | `keyBg` | `keyPressedBg` | `keyShadow` | `fnKeyBg` | `accentBg` | `accentText` | `keyMainText` | `keySubText` | `keyEnHintText` | `candPrimaryBg` | `candPrimaryText` | `warnBg` | `warnText` | Radius |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| `sakura_milk` | 櫻花奶霜 | No | `#FFF6F8` | `#FFFFFF` | `#F3DCE3` | `#3A1C26` | `#7A5160` | `#F8E8EE` | `#FDF2F5` | `#FFFFFF` | `#FFFFFF` | `#F9D5E1` | `#E6C5D0` | `#F2D9E2` | `#BE185D` | `#FFFFFF` | `#3A1C26` | `#7A5160` | `#8F6474` | `#FCE7F3` | `#9D174D` | `#FEF3C7` | `#92400E` | 9.0 |
| `butter_cream` | 奶油布丁 | No | `#FFFBF0` | `#FFFFFF` | `#EFE3C2` | `#332510` | `#735C36` | `#F6EDD6` | `#FBF5E6` | `#FFFFFF` | `#FFFFFF` | `#F5E2B3` | `#E0D0A8` | `#EFE2BE` | `#B45309` | `#FFFFFF` | `#332510` | `#735C36` | `#8A7046` | `#FEF3C7` | `#92400E` | `#FEE2E2` | `#991B1B` | 9.0 |
| `lavender_mist` | 薰衣草霧 | No | `#F7F5FF` | `#FFFFFF` | `#E2DCF5` | `#241B3D` | `#5E5280` | `#EAE5FA` | `#F3F0FC` | `#FFFFFF` | `#FFFFFF` | `#DDD6FE` | `#CFC7EB` | `#DFD8F5` | `#6D28D9` | `#FFFFFF` | `#241B3D` | `#5E5280` | `#736699` | `#EDE9FE` | `#5B21B6` | `#FEF3C7` | `#92400E` | 9.0 |

### 3.5 俏皮與活力（3 款）

| ID | 名稱 | Dark | `appBg` | `appSurface` | `appBorder` | `appTextPrimary` | `appTextSecondary` | `imeBg` | `imeToolbarBg` | `imeCandidateBg` | `keyBg` | `keyPressedBg` | `keyShadow` | `fnKeyBg` | `accentBg` | `accentText` | `keyMainText` | `keySubText` | `keyEnHintText` | `candPrimaryBg` | `candPrimaryText` | `warnBg` | `warnText` | Radius |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| `citrus_soda` | 青柚汽水 | No | `#F6FCEB` | `#FFFFFF` | `#D7ECB8` | `#1C2E0E` | `#4E6938` | `#E7F4D5` | `#F1F9E6` | `#FFFFFF` | `#FFFFFF` | `#D4EEAC` | `#C1DA9D` | `#D8EBC0` | `#4D7C0F` | `#FFFFFF` | `#1C2E0E` | `#4E6938` | `#607D48` | `#ECFCCB` | `#3F6212` | `#FEF3C7` | `#92400E` | 8.5 |
| `coral_peach` | 蜜桃珊瑚 | No | `#FFF6F2` | `#FFFFFF` | `#F6DCD1` | `#3A1E15` | `#7D5244` | `#FBE8DF` | `#FDF2ED` | `#FFFFFF` | `#FFFFFF` | `#FAD3C3` | `#E7C4B6` | `#F5D8CB` | `#C2410C` | `#FFFFFF` | `#3A1E15` | `#7D5244` | `#946556` | `#FFEDD5` | `#9A3412` | `#FEE2E2` | `#991B1B` | 8.5 |
| `retro_pop` | 復古像素派 | No | `#F5F3FF` | `#FFFFFF` | `#D8D4F2` | `#1A173B` | `#4F4B7A` | `#E6E2FA` | `#F0EEFD` | `#FFFFFF` | `#FFFDF5` | `#FDE68A` | `#C4BFE6` | `#D6E4FF` | `#E11D48` | `#FFFFFF` | `#1A173B` | `#4F4B7A` | `#625D91` | `#FFE4E6` | `#BE123C` | `#FEF3C7` | `#92400E` | 5.5 |

### 3.6 科技與極客（3 款）

| ID | 名稱 | Dark | `appBg` | `appSurface` | `appBorder` | `appTextPrimary` | `appTextSecondary` | `imeBg` | `imeToolbarBg` | `imeCandidateBg` | `keyBg` | `keyPressedBg` | `keyShadow` | `fnKeyBg` | `accentBg` | `accentText` | `keyMainText` | `keySubText` | `keyEnHintText` | `candPrimaryBg` | `candPrimaryText` | `warnBg` | `warnText` | Radius |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| `cyber_cyan` | 賽博青光 | Yes | `#0C1117` | `#131B24` | `#223244` | `#E6F4FA` | `#84A9BF` | `#090E14` | `#101720` | `#131B24` | `#1B2634` | `#1F4759` | `#05080C` | `#141E2B` | `#22D3EE` | `#061A21` | `#E6F4FA` | `#7AB7CC` | `#5F99AE` | `#113745` | `#67E8F9` | `#3B2414` | `#FCD34D` | 6.5 |
| `matrix_terminal` | 終端機綠 | Yes | `#060A07` | `#0C140E` | `#1A2E20` | `#D1FAE5` | `#6EE7B7` | `#040805` | `#0A110C` | `#0C140E` | `#111E15` | `#1A3823` | `#020503` | `#0C170F` | `#22C55E` | `#04140A` | `#D1FAE5` | `#6EE7B7` | `#4ADE80` | `#0E2E19` | `#86EFAC` | `#3B2611` | `#FDE047` | 5.0 |
| `titanium_silver` | 鈦金屬銀 | No | `#F1F3F5` | `#F9FAFB` | `#D5DAE0` | `#181C22` | `#505866` | `#DFE3E8` | `#ECEFF2` | `#F7F8FA` | `#F9FAFB` | `#CFD6DF` | `#BFC6CF` | `#CFD5DC` | `#334155` | `#FFFFFF` | `#181C22` | `#505866` | `#646D7C` | `#E2E8F0` | `#1E293B` | `#FEF3C7` | `#92400E` | 6.5 |

### 3.7 迷幻與特色（2 款）

| ID | 名稱 | Dark | `appBg` | `appSurface` | `appBorder` | `appTextPrimary` | `appTextSecondary` | `imeBg` | `imeToolbarBg` | `imeCandidateBg` | `keyBg` | `keyPressedBg` | `keyShadow` | `fnKeyBg` | `accentBg` | `accentText` | `keyMainText` | `keySubText` | `keyEnHintText` | `candPrimaryBg` | `candPrimaryText` | `warnBg` | `warnText` | Radius |
| :--- | :--- | :---: | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| `vapor_neon` | 霓虹迷幻 | Yes | `#120A24` | `#1C1136` | `#342061` | `#F8ECFF` | `#C4A5E8` | `#0E071D` | `#160C2B` | `#1C1136` | `#251747` | `#43247A` | `#080412` | `#1D1138` | `#F472B6` | `#240617` | `#F8ECFF` | `#7DD3FC` | `#C084FC` | `#3A1754` | `#F9A8D4` | `#422019` | `#FDE047` | 8.0 |
| `aurora_dream` | 極光幻夜 | Yes | `#09101D` | `#111B2E` | `#233554` | `#EAF6FF` | `#96B5D4` | `#070C17` | `#0E1728` | `#111B2E` | `#18253D` | `#233C5E` | `#040810` | `#121E33` | `#34D399` | `#051B14` | `#EAF6FF` | `#A78BFA` | `#6EE7B7` | `#13343A` | `#6EE7B7` | `#3B2318` | `#FCD34D` | 8.0 |
