import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const STORE_DIR = path.join(ROOT, "store-assets");
const SHOTS_DIR = path.join(STORE_DIR, "screenshots");
const WEB_SHOTS_DIR = path.join(ROOT, "web-site", "screenshots");

const CHROME_CANDIDATES = [
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
];
const BROWSER = CHROME_CANDIDATES.find((p) => fs.existsSync(p));
if (!BROWSER) {
  throw new Error("No Chromium/Chrome/Edge executable found for headless rendering.");
}

fs.mkdirSync(SHOTS_DIR, { recursive: true });
fs.mkdirSync(WEB_SHOTS_DIR, { recursive: true });

// Exact DESIGN.md `breeze_mint` (海鹽薄荷) tokens
const T = {
  appBg: "#F6FAF9",
  appSurface: "#FFFFFF",
  appBorder: "#E0ECE8",
  appText: "#12201E",
  appText2: "#455D59",
  imeBg: "#E6F0ED",
  imeToolbar: "#F2F8F6",
  imeCand: "#FFFFFF",
  keyBg: "#FFFFFF",
  keyPressed: "#D1EAE5",
  keyShadow: "#C8DBD5",
  fnBg: "#D4E6E1",
  accentBg: "#0F766E",
  accentText: "#FFFFFF",
  accentLite: "#0D9488",
  keyMain: "#12201E",
  keySub: "#4A6560",
  keyEn: "#5B7A74",
  candPriBg: "#DDF3EF",
  candPriText: "#0F5E57",
  warnBg: "#FEF3C7",
  warnText: "#92400E",
  coral: "#E11D48",
};

const BASE_CSS = `
* { box-sizing: border-box; margin: 0; padding: 0; }
html, body {
  overflow: hidden;
  font-family: "Noto Sans TC", "Microsoft JhengHei", "PingFang TC", system-ui, sans-serif;
  -webkit-font-smoothing: antialiased;
  color: ${T.appText};
}
`;

function zenSealSvg(size = 240) {
  return `<svg width="${size}" height="${size}" viewBox="0 0 100 100" fill="none" xmlns="http://www.w3.org/2000/svg">
    <rect x="3" y="3" width="94" height="94" rx="21" fill="#F6FAF9" stroke="#0F766E" stroke-width="2.6"/>
    <path d="M31.5 31.5 C43.5 28.2 56.5 28.2 68.5 31.5 C71.6 32.4 73.2 35.1 73.9 39.2 L77.4 61.5 C78.4 67.6 74.6 71.5 68.4 71.5 L31.6 71.5 C25.4 71.5 21.6 67.6 22.6 61.5 L26.1 39.2 C26.8 35.1 28.4 32.4 31.5 31.5 Z" stroke="#12201E" stroke-width="5.2" stroke-linecap="round" stroke-linejoin="round"/>
    <path d="M32.8 40.2 C36.2 44.0 37.8 57.8 41.2 58.6 C44.5 59.4 47.0 44.8 50.0 44.8 C53.0 44.8 55.5 59.4 58.8 58.6 C62.3 57.8 64.8 41.8 72.8 36.6" stroke="#12201E" stroke-width="5.2" stroke-linecap="round" stroke-linejoin="round"/>
    <circle cx="82.5" cy="70.8" r="4.0" fill="#0D9488"/>
  </svg>`;
}

function phoneShell(innerHtml, subtitle = "") {
  return `
  <div class="phone-frame">
    <div class="phone-screen">
      <div class="status-bar">
        <span>16:50</span>
        <span class="camera-dot"></span>
        <span>5G · 92%</span>
      </div>
      ${subtitle ? `<div class="screen-note">${subtitle}</div>` : ""}
      ${innerHtml}
    </div>
  </div>`;
}

function screenPage({ pill, title, sub, bodyHtml, extraCss = "" }) {
  return `<!doctype html><html lang="zh-Hant"><head><meta charset="utf-8"/><style>
  ${BASE_CSS}
  body {
    width: 1080px;
    height: 1920px;
    background: linear-gradient(170deg, #F4FAF8 0%, #E8F3F0 55%, #E0EFEA 100%);
    padding: 36px;
    display: flex;
  }
  .frame {
    flex: 1;
    border: 2.5px solid #CFE4DE;
    border-radius: 40px;
    background: linear-gradient(180deg, rgba(255,255,255,0.48) 0%, rgba(232,243,240,0.42) 100%);
    padding: 54px 48px 50px;
    display: flex;
    flex-direction: column;
    align-items: center;
  }
  .pill {
    display: inline-flex;
    align-items: center;
    gap: 12px;
    padding: 11px 28px;
    border-radius: 999px;
    background: #FFFFFF;
    border: 2px solid #D4E4DF;
    font-size: 28px;
    font-weight: 700;
    color: #0F5E57;
    box-shadow: 0 4px 12px rgba(18,32,30,0.05);
  }
  .pill-dot {
    width: 12px; height: 12px; border-radius: 50%; background: #0F766E;
  }
  h1 {
    margin-top: 28px;
    font-size: 62px;
    font-weight: 900;
    letter-spacing: -0.02em;
    color: ${T.appText};
    text-align: center;
    line-height: 1.18;
  }
  .sub {
    margin-top: 16px;
    font-size: 31px;
    font-weight: 500;
    color: ${T.appText2};
    text-align: center;
    line-height: 1.4;
    max-width: 900px;
  }
  .phone-frame {
    margin-top: 44px;
    width: 870px;
    flex: 1;
    background: #20302E;
    border-radius: 62px;
    padding: 18px;
    box-shadow: 0 28px 60px rgba(15, 62, 57, 0.16), 0 6px 18px rgba(18,32,30,0.08);
    display: flex;
  }
  .phone-screen {
    flex: 1;
    border-radius: 46px;
    background: ${T.appBg};
    overflow: hidden;
    display: flex;
    flex-direction: column;
    position: relative;
  }
  .status-bar {
    height: 68px;
    padding: 18px 40px 0;
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-size: 25px;
    font-weight: 700;
    color: ${T.appText};
    position: relative;
  }
  .camera-dot {
    position: absolute;
    left: 50%; top: 20px; transform: translateX(-50%);
    width: 24px; height: 24px; border-radius: 50%;
    background: #20302E;
  }
  .screen-note {
    text-align: center;
    font-size: 21px;
    color: ${T.appText2};
    font-weight: 600;
    padding: 8px 0 12px;
  }
  .chat-area {
    flex: 1;
    padding: 12px 32px 22px;
    display: flex;
    flex-direction: column;
    gap: 20px;
  }
  .bubble {
    max-width: 84%;
    padding: 20px 26px;
    border-radius: 26px;
    font-size: 31px;
    line-height: 1.46;
    font-weight: 500;
  }
  .bubble.in {
    align-self: flex-start;
    background: #FFFFFF;
    border: 1.8px solid #D8E8E3;
    color: ${T.appText};
    border-bottom-left-radius: 8px;
    box-shadow: 0 3px 10px rgba(18,32,30,0.04);
  }
  .bubble.out {
    align-self: flex-end;
    background: ${T.candPriBg};
    border: 1.8px solid #BCE3DB;
    color: ${T.candPriText};
    border-bottom-right-radius: 8px;
  }
  .input-bar {
    margin: 0 26px 22px;
    height: 92px;
    background: #FFFFFF;
    border: 2.2px solid #CDE2DC;
    border-radius: 46px;
    padding: 0 18px 0 34px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    box-shadow: 0 4px 14px rgba(15, 118, 110, 0.06);
  }
  .input-text {
    font-size: 32px;
    color: ${T.appText};
    font-weight: 500;
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .composing-u {
    border-bottom: 4px solid ${T.accentBg};
    padding-bottom: 2px;
    font-weight: 700;
    color: ${T.candPriText};
  }
  .send-btn {
    width: 64px; height: 64px; border-radius: 50%;
    background: ${T.accentBg};
    display: flex; align-items: center; justify-content: center;
    color: #FFFFFF;
    font-size: 30px; font-weight: 900;
  }
  /* IME Base */
  .ime-wrap {
    background: ${T.imeBg};
    border-top: 2px solid #CFE0DA;
    position: relative;
  }
  .reading-pill {
    position: absolute;
    left: 20px; top: -48px;
    background: #FFFFFF;
    border: 2px solid #C8DDD7;
    border-radius: 14px 14px 0 0;
    border-bottom: none;
    padding: 6px 18px;
    font-size: 27px;
    font-weight: 800;
    color: ${T.accentBg};
    letter-spacing: 3px;
    box-shadow: 0 -4px 12px rgba(18,32,30,0.06);
  }
  .ime-toolbar {
    height: 76px;
    background: ${T.imeToolbar};
    border-bottom: 1.5px solid #D5E5E0;
    padding: 0 18px;
    display: flex;
    align-items: center;
    justify-content: space-between;
  }
  .tb-group { display: flex; align-items: center; gap: 12px; }
  .tb-chip {
    height: 48px; min-width: 56px; padding: 0 16px;
    border-radius: 12px;
    background: #E2EFEA;
    border: 1.5px solid #C8DDD6;
    color: ${T.appText};
    font-size: 24px; font-weight: 800;
    display: flex; align-items: center; justify-content: center;
  }
  .tb-chip.active {
    background: ${T.candPriBg};
    border-color: #9ED5CA;
    color: ${T.candPriText};
  }
  .tb-icon {
    width: 52px; height: 48px; border-radius: 12px;
    background: #E2EFEA;
    border: 1.5px solid #C8DDD6;
    color: ${T.appText};
    font-size: 26px; font-weight: 700;
    display: flex; align-items: center; justify-content: center;
  }
  .cand-bar {
    height: 76px;
    background: ${T.imeCand};
    border-bottom: 1.5px solid #D8E7E2;
    padding: 0 16px;
    display: flex;
    align-items: center;
    gap: 12px;
  }
  .cand {
    padding: 10px 22px;
    border-radius: 14px;
    font-size: 28px;
    font-weight: 700;
    color: ${T.appText};
    background: #F2F8F6;
    border: 1.5px solid #DCEBE6;
  }
  .cand.pri {
    background: ${T.candPriBg};
    border-color: #8FD1C5;
    color: ${T.candPriText};
  }
  .kb-body {
    padding: 12px 10px 22px;
    display: flex;
    flex-direction: column;
    gap: 10px;
  }
  .kb-row {
    display: flex;
    gap: 8px;
  }
  .k {
    flex: 1;
    height: 88px;
    border-radius: 14px;
    background: ${T.keyBg};
    box-shadow: 0 3px 0 ${T.keyShadow};
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 35px;
    font-weight: 700;
    color: ${T.keyMain};
    position: relative;
  }
  .k .sub-k {
    position: absolute;
    right: 8px; top: 5px;
    font-size: 18px;
    font-weight: 600;
    color: ${T.keySub};
  }
  .k.fn {
    background: ${T.fnBg};
    box-shadow: 0 3px 0 #B6CFC8;
    font-size: 26px;
    font-weight: 800;
  }
  .k.accent {
    background: ${T.accentBg};
    box-shadow: 0 3px 0 #0A524C;
    color: ${T.accentText};
    font-size: 32px;
  }
  .k.space {
    font-size: 26px;
    font-weight: 700;
    color: ${T.appText2};
  }
  ${extraCss}
  </style></head><body>
    <div class="frame">
      <div class="pill"><span class="pill-dot"></span><span>${pill}</span></div>
      <h1>${title}</h1>
      <div class="sub">${sub}</div>
      ${bodyHtml}
    </div>
  </body></html>`;
}

function daqianRows(highlight123 = false) {
  const rows = [
    [["ㄅ","1"],["ㄉ","2"],["ˇ","3"],["ˋ","4"],["ㄓ","5"],["ˊ","6"],["˙","7"],["ㄚ","8"],["ㄞ","9"],["ㄢ","0"]],
    [["ㄆ","@"],["ㄊ","#"],["ㄍ","$"],["ㄐ","%"],["ㄔ","&"],["ㄗ","*"],["ㄧ","-"],["ㄛ","+"],["ㄟ","("],["ㄣ",")"]],
    [["ㄇ","!"],["ㄋ","?"],["ㄎ",":"],["ㄑ",";"],["ㄕ","/"],["ㄘ","~"],["ㄨ","\""],["ㄜ","'"],["ㄠ","."],["ㄤ","="]],
    [["ㄈ",""],["ㄌ",""],["ㄏ",""],["ㄒ",""],["ㄖ",""],["ㄙ",""],["ㄩ",""],["ㄝ",","],["ㄡ","."],["ㄥ","?"]],
  ];
  return rows
    .map(
      (r) =>
        `<div class="kb-row">${r
          .map(([m, s]) => `<div class="k">${m}${s ? `<span class="sub-k">${s}</span>` : ""}</div>`)
          .join("")}</div>`
    )
    .join("") +
    `<div class="kb-row">
      <div class="k fn" style="flex:1.25;">中/En<span class="sub-k" style="color:${T.accentBg};font-weight:800;">繁</span></div>
      <div class="k fn" style="flex:1.05;${highlight123 ? `background:${T.candPriBg};border:2.5px solid ${T.accentBg};color:${T.candPriText};` : ""}">123</div>
      <div class="k" style="flex:0.8;">，</div>
      <div class="k space" style="flex:3.0;">空白 / 一聲</div>
      <div class="k" style="flex:0.8;">。</div>
      <div class="k fn" style="flex:0.85;">兒</div>
      <div class="k fn" style="flex:1.15;">⌫</div>
      <div class="k accent" style="flex:1.35;">↵</div>
    </div>`;
}

function imeToolbar(active = "zh") {
  return `<div class="ime-toolbar">
    <div class="tb-group">
      <div class="tb-chip ${active === "zh" ? "active" : ""}">繁</div>
      <div class="tb-icon">
        <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"><rect x="6" y="4" width="12" height="16" rx="2"/><path d="M9 4h6v3H9z"/></svg>
      </div>
      <div class="tb-chip ${active === "tx" ? "active" : ""}">a文</div>
    </div>
    <div class="tb-group">
      <div class="tb-icon">◀</div>
      <div class="tb-icon">▶</div>
      <div class="tb-icon">
        <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="3"/><path d="M12 2v3M12 19v3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M2 12h3M19 12h3M4.9 19.1L7 17M17 7l2.1-2.1"/></svg>
      </div>
    </div>
  </div>`;
}

// 1. Feature Graphic (1024 x 500)
const featureHtml = `<!doctype html><html lang="zh-Hant"><head><meta charset="utf-8"/><style>
${BASE_CSS}
body {
  width: 1024px; height: 500px;
  background: linear-gradient(135deg, #F6FAF9 0%, #E8F4F0 60%, #DCEDE8 100%);
  padding: 20px;
  display: flex;
}
.card {
  flex: 1;
  border: 2px solid #CFE4DE;
  border-radius: 26px;
  background: linear-gradient(145deg, rgba(255,255,255,0.68) 0%, rgba(232,243,240,0.48) 100%);
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 54px;
  padding: 0 56px;
  position: relative;
  overflow: hidden;
}
.glow {
  position: absolute;
  right: -80px; top: -80px;
  width: 340px; height: 340px; border-radius: 50%;
  background: radial-gradient(circle, rgba(15,118,110,0.10) 0%, rgba(15,118,110,0) 70%);
}
.logo-wrap {
  filter: drop-shadow(0 14px 28px rgba(15, 94, 87, 0.14));
  flex-shrink: 0;
}
.info { display: flex; flex-direction: column; align-items: flex-start; position: relative; z-index: 1; }
.badge {
  display: inline-flex; align-items: center; gap: 9px;
  padding: 6px 18px; border-radius: 999px;
  background: #FFFFFF; border: 1.5px solid #CFE4DE;
  font-size: 18px; font-weight: 700; color: #0F5E57;
}
.dot { width: 9px; height: 9px; border-radius: 50%; background: #0F766E; }
.t-main { margin-top: 14px; font-size: 62px; font-weight: 900; color: #12201E; line-height: 1.08; letter-spacing: -0.02em; }
.t-en { margin-top: 6px; font-size: 28px; font-weight: 800; color: #0F766E; letter-spacing: 0.01em; }
.desc { margin-top: 14px; font-size: 20px; font-weight: 500; color: #455D59; line-height: 1.5; }
.tags { margin-top: 20px; display: flex; gap: 10px; }
.tag {
  padding: 7px 16px; border-radius: 999px;
  background: #FFFFFF; border: 1.5px solid #CBE0DA;
  font-size: 16px; font-weight: 700; color: #12201E;
}
.tag.hi {
  background: #DDF3EF; border-color: #9DD3C8; color: #0F5E57;
}
</style></head><body>
  <div class="card">
    <div class="glow"></div>
    <div class="logo-wrap">${zenSealSvg(224)}</div>
    <div class="info">
      <div class="badge"><span class="dot"></span><span>預設離線防竊資 · 鍵盤實體零聯網</span></div>
      <div class="t-main">鍵盤漫遊</div>
      <div class="t-en">Keyboard-Wander</div>
      <div class="desc">台灣注音・雙拼五筆畫・離線語音・全螢幕草書手寫<br/>本地 AES-256 加密與抗量子雙簽章守護</div>
      <div class="tags">
        <span class="tag">鍵盤 0 聯網 0 廣告</span>
        <span class="tag">8 向十字盲撥</span>
        <span class="tag hi">永久免費・零訂閱陷阱</span>
      </div>
    </div>
  </div>
</body></html>`;

// 2. Screenshot 01 — Zhuyin Shorthand & Segment Edit (Light Breeze Mint)
const shot01 = screenPage({
  pill: "道地台灣注音・按反容錯＆分段改詞",
  title: "注音整句選字 ＆ 首碼簡拼",
  sub: "輸入 ㄋㄕㄅㄕ 秒出「你是不是」・支援聲韻按反與長句點選改詞",
  bodyHtml: phoneShell(`
    <div class="chat-area">
      <div class="bubble in">今天晚上七點要不要一起吃拉麵？</div>
      <div class="bubble out">好啊！我六點半下班直接過去～</div>
      <div class="bubble in">對了你上次推薦的那套離線鍵盤叫什麼名字？</div>
    </div>
    <div class="input-bar">
      <div class="input-text"><span class="composing-u">你是不是</span><span>說鍵盤漫遊！</span></div>
      <div class="send-btn">➤</div>
    </div>
    <div class="ime-wrap">
      <div class="reading-pill">ㄋ | ㄕ | ㄅ | ㄕ</div>
      ${imeToolbar("zh")}
      <div class="cand-bar">
        <div class="cand pri">你是不是</div>
        <div class="cand">那是表示</div>
        <div class="cand">你是博士</div>
        <div class="cand">ㄋㄕㄅㄕ</div>
      </div>
      <div class="kb-body">${daqianRows()}</div>
    </div>
  `, "LINE · 家人群組（飛航離線也能打）"),
});

// 3. Screenshot 02 — Eight-way Flick Cross (Light Breeze Mint)
const shot02 = screenPage({
  pill: "單手盲撥效率倍增",
  title: "[123] 八向十字快捷盤",
  sub: "長按 [123] 八個方向秒開語音、手寫、翻譯、剪貼簿與隱身模式",
  extraCss: `
    .flick-overlay {
      position: absolute;
      left: 56px; right: 170px; bottom: 112px;
      background: rgba(255,255,255,0.97);
      border: 2.5px solid #0F766E;
      border-radius: 26px;
      padding: 16px;
      display: grid;
      grid-template-columns: repeat(3, 1fr);
      gap: 12px;
      box-shadow: 0 20px 44px rgba(15, 94, 87, 0.22);
    }
    .fcell {
      height: 76px;
      border-radius: 16px;
      background: #EEF6F4;
      border: 1.5px solid #CFE3DD;
      display: flex; align-items: center; justify-content: center;
      font-size: 27px; font-weight: 800; color: #12201E;
    }
    .fcell.center {
      background: #F6FAF9;
      color: #455D59;
      border-style: dashed;
    }
    .fcell.active {
      background: #0F766E;
      color: #FFFFFF;
      border-color: #0F766E;
      box-shadow: 0 6px 16px rgba(15,118,110,0.3);
    }
    .fcell.dim {
      background: #F4F8F7;
      border-style: dashed;
      color: #6B8480;
      font-weight: 600;
      font-size: 24px;
    }
    .kb-dim { opacity: 0.42; }
  `,
  bodyHtml: phoneShell(`
    <div class="chat-area">
      <div class="bubble in">請問這個專案的聯絡信箱與地址可以再傳一次嗎？</div>
      <div class="bubble out">沒問題，我從加密釘選剪貼簿直接貼給你！</div>
    </div>
    <div class="input-bar">
      <div class="input-text" style="color:#647D78;">按住 [123] 往右滑開剪貼簿...</div>
      <div class="send-btn">➤</div>
    </div>
    <div class="ime-wrap">
      ${imeToolbar("zh")}
      <div class="kb-body kb-dim">${daqianRows(true)}</div>
      <div class="flick-overlay">
        <div class="fcell">↖ 翻譯</div>
        <div class="fcell">↑ 語音</div>
        <div class="fcell">↗ 手寫</div>
        <div class="fcell">← 設定</div>
        <div class="fcell center">× 取消</div>
        <div class="fcell active">→ 剪貼簿</div>
        <div class="fcell dim">↙ 可自訂</div>
        <div class="fcell">↓ 隱身</div>
        <div class="fcell">↘ 尺寸</div>
      </div>
    </div>
  `, "0.1 秒盲撥觸發・中央永遠為安全取消"),
});

// 4. Screenshot 03 — Dual-mode Voice with v1.4.1 Coral 11-bar Running Wave (Light Breeze Mint)
const waveBars11 = [0.22, 0.42, 0.68, 0.50, 0.90, 1.0, 0.80, 0.46, 0.72, 0.38, 0.20];
const waveSvg = `<svg width="108" height="38" viewBox="0 0 108 38" xmlns="http://www.w3.org/2000/svg">
  ${waveBars11
    .map((amp, i) => {
      const x = 9 + i * 9;
      const half = Math.max(2, amp * 16);
      return `<line x1="${x}" y1="${19 - half}" x2="${x}" y2="${19 + half}" stroke="#FFFFFF" stroke-width="3.2" stroke-linecap="round"/>`;
    })
    .join("")}
</svg>`;

const shot03 = screenPage({
  pill: "預設離線・亦可自主選用 Google 語音",
  title: "雙模語音轉寫・本地安全優先",
  sub: "支援離線 Whisper / Zipformer，亦可手動切換 Google 語音",
  extraCss: `
    .voice-bar {
      height: 88px;
      background: ${T.imeToolbar};
      border-bottom: 1.5px solid #D5E5E0;
      padding: 0 18px;
      display: flex;
      align-items: center;
      gap: 12px;
    }
    .v-back { font-size: 36px; font-weight: 700; color: ${T.appText}; padding: 0 6px; }
    .v-pill {
      padding: 8px 18px; border-radius: 999px;
      background: ${T.candPriBg}; border: 1.5px solid #9BD4C9;
      font-size: 23px; font-weight: 800; color: ${T.candPriText};
    }
    .v-eng {
      padding: 8px 18px; border-radius: 999px;
      background: ${T.accentBg};
      font-size: 22px; font-weight: 800; color: #FFFFFF;
    }
    .v-status {
      flex: 1;
      font-size: 25px; font-weight: 700; color: ${T.appText};
      padding-left: 4px;
    }
    .v-gear {
      width: 54px; height: 50px; border-radius: 14px;
      background: ${T.fnBg}; display: flex; align-items: center; justify-content: center;
      color: ${T.appText}; font-size: 26px;
    }
    .v-capsule {
      width: 140px; height: 60px; border-radius: 999px;
      background: #E11D48;
      box-shadow: 0 0 0 6px rgba(225, 29, 72, 0.20), 0 6px 14px rgba(225, 29, 72, 0.28);
      display: flex; align-items: center; justify-content: center;
    }
    .v-grid {
      display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px;
      padding: 14px 12px 10px;
    }
    .v-key {
      height: 76px; border-radius: 14px;
      background: #FFFFFF; box-shadow: 0 3px 0 ${T.keyShadow};
      display: flex; align-items: center; justify-content: center;
      font-size: 30px; font-weight: 700; color: ${T.appText};
    }
    .v-bottom {
      display: flex; gap: 10px; padding: 4px 12px 14px;
    }
    .v-foot {
      text-align: center; font-size: 20px; color: ${T.appText2};
      padding-bottom: 18px; font-weight: 600;
    }
  `,
  bodyHtml: phoneShell(`
    <div class="chat-area">
      <div class="bubble in">會議紀錄等等要整理給大家，你可以先口述大綱嗎？</div>
      <div class="bubble out">明天上午十點確認 Android 封閉測試名單，下午三點同步更新官網操作教學與抗量子簽章驗證清單，確認無誤後準備送審！</div>
    </div>
    <div class="input-bar">
      <div class="input-text"><span class="composing-u">語音轉寫完全在手機本地完成</span></div>
      <div class="send-btn">➤</div>
    </div>
    <div class="ime-wrap">
      <div class="voice-bar">
        <div class="v-back">‹</div>
        <div class="v-pill">ZH 繁</div>
        <div class="v-eng">Whisper ▾</div>
        <div class="v-status">即時轉譯中</div>
        <div class="v-gear"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="${T.appText2}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.604.852.997 1.51 1H21a2 2 0 1 1 0 4h-.09c-.658.003-1.25.396-1.51 1z"/></svg></div>
        <div class="v-capsule">${waveSvg}</div>
      </div>
      <div class="v-grid">
        <div class="v-key">，</div>
        <div class="v-key">。</div>
        <div class="v-key">？</div>
        <div class="v-key">的</div>
        <div class="v-key">嗎</div>
        <div class="v-key">謝謝</div>
      </div>
      <div class="v-bottom">
        <div class="k fn" style="flex:1.15;">鍵盤</div>
        <div class="k space" style="flex:2.4;">空白鍵</div>
        <div class="k fn" style="flex:0.95;">⌫</div>
        <div class="k accent" style="flex:1.45;">送出 ↵</div>
      </div>
      <div class="v-foot">預設 100% 離線・11 條細密動態收音波紋・可隨時切換 Google 語音</div>
    </div>
  `, "✈ 飛航模式已開啟・零雲端上傳"),
});

// 5. Screenshot 04 — Fullscreen Handwriting (Light Breeze Mint)
const shot04 = screenPage({
  pill: "長輩與生僻字救星",
  title: "全螢幕草書連寫 ＆ 注音反查",
  sub: "書寫時筆跡自動置頂不擋手，生僻字即時標註注音讀音",
  extraCss: `
    .hw-stage {
      flex: 1;
      position: relative;
      display: flex; flex-direction: column;
    }
    .hw-svg-wrap {
      position: absolute; inset: 170px 0 110px 0;
      display: flex; align-items: center; justify-content: center;
      pointer-events: none;
    }
    .hw-cand-bar {
      height: 112px;
      background: #FFFFFF;
      border-top: 2px solid #CFE0DA;
      border-bottom: 1.5px solid #D8E7E2;
      padding: 12px 16px;
      display: flex; gap: 12px; align-items: center;
    }
    .hw-card {
      width: 118px; height: 86px; border-radius: 16px;
      background: #F2F8F6; border: 1.8px solid #D4E4DF;
      display: flex; flex-direction: column; align-items: center; justify-content: center;
    }
    .hw-card.pri {
      background: ${T.candPriBg}; border: 2.5px solid ${T.accentBg};
    }
    .hw-ch { font-size: 36px; font-weight: 900; color: ${T.appText}; line-height: 1.05; }
    .hw-card.pri .hw-ch { color: ${T.candPriText}; }
    .hw-py { font-size: 18px; font-weight: 700; color: ${T.appText2}; margin-top: 2px; }
    .hw-card.pri .hw-py { color: ${T.accentBg}; }
  `,
  bodyHtml: phoneShell(`
    <div class="hw-stage">
      <div class="chat-area">
        <div class="bubble in">這個「鬱」字怎麼唸啊？我忘記注音了</div>
        <div class="bubble out">直接手寫就會自動標出注音讀音喔！</div>
      </div>
      <div class="hw-svg-wrap">
        <svg width="460" height="460" viewBox="0 0 320 320" fill="none" xmlns="http://www.w3.org/2000/svg">
          <rect x="28" y="28" width="264" height="264" rx="28" fill="#F2F8F6" stroke="#CFE3DD" stroke-width="2.5" stroke-dasharray="10 10"/>
          <line x1="160" y1="36" x2="160" y2="284" stroke="#DCECE7" stroke-width="2" stroke-dasharray="6 8"/>
          <line x1="36" y1="160" x2="284" y2="160" stroke="#DCECE7" stroke-width="2" stroke-dasharray="6 8"/>
          <text x="160" y="218" text-anchor="middle" font-family="'KaiTi', 'DFKai-SB', 'BiauKai', 'Noto Serif TC', serif" font-size="206" font-weight="500" fill="none" stroke="#5EEAD4" stroke-width="14" stroke-linejoin="round" opacity="0.45">鬱</text>
          <text x="160" y="218" text-anchor="middle" font-family="'KaiTi', 'DFKai-SB', 'BiauKai', 'Noto Serif TC', serif" font-size="206" font-weight="500" fill="#0F766E" stroke="#0F766E" stroke-width="2.2" stroke-linejoin="round">鬱</text>
        </svg>
      </div>
      <div class="input-bar">
        <div class="input-text"><span class="composing-u">鬱</span></div>
        <div class="send-btn">➤</div>
      </div>
    </div>
    <div class="ime-wrap">
      <div class="hw-cand-bar">
        <div class="hw-card pri"><div class="hw-ch">鬱</div><div class="hw-py">ㄩˋ</div></div>
        <div class="hw-card"><div class="hw-ch">林</div><div class="hw-py">ㄌㄧㄣˊ</div></div>
        <div class="hw-card"><div class="hw-ch">森</div><div class="hw-py">ㄙㄣ</div></div>
        <div class="hw-card"><div class="hw-ch">彬</div><div class="hw-py">ㄅㄧㄣ</div></div>
      </div>
      <div class="kb-body" style="padding:12px 10px 22px;">
        <div class="kb-row">
          <div class="k fn" style="flex:1.15;">鍵盤</div>
          <div class="k" style="flex:0.8;">，</div>
          <div class="k space" style="flex:2.2;">空白鍵</div>
          <div class="k fn" style="flex:1.1;background:${T.candPriBg};color:${T.candPriText};border:1.8px solid #8FD1C5;">⤡ 恢復</div>
          <div class="k fn" style="flex:0.9;">⌫</div>
          <div class="k accent" style="flex:1.2;">↵</div>
        </div>
      </div>
    </div>
  `, "全螢幕透明手寫・直接跨螢幕連筆書寫"),
});

// 6. Screenshot 05 — 22 Themes & Live Resize (Light Breeze Mint)
const shot05 = screenPage({
  pill: "22 套無障礙深淺主題",
  title: "現場拖拉調高度 ＆ 多彩換膚",
  sub: "直接於真實鍵盤畫面拖拉高度、底部抬高與左右單手縮排",
  extraCss: `
    .set-wrap { padding: 14px 30px; flex: 1; display: flex; flex-direction: column; gap: 20px; }
    .set-head { display: flex; align-items: center; justify-content: space-between; }
    .set-brand { display: flex; align-items: center; gap: 14px; }
    .set-brand-t { font-size: 32px; font-weight: 900; color: ${T.appText}; }
    .set-brand-s { font-size: 20px; color: ${T.appText2}; font-weight: 600; }
    .armor-pill {
      padding: 8px 18px; border-radius: 999px;
      background: ${T.candPriBg}; color: ${T.candPriText};
      font-size: 21px; font-weight: 800; border: 1.5px solid #9AD3C8;
    }
    .set-card {
      background: #FFFFFF;
      border: 2px solid ${T.appBorder};
      border-radius: 22px;
      padding: 20px 22px;
      box-shadow: 0 4px 14px rgba(18,32,30,0.04);
    }
    .set-ctitle { font-size: 26px; font-weight: 800; color: ${T.appText}; margin-bottom: 14px; }
    .theme-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; }
    .tchip {
      height: 62px; border-radius: 14px;
      display: flex; align-items: center; justify-content: center;
      font-size: 22px; font-weight: 800;
      border: 2px solid transparent;
    }
    .resize-pill {
      position: absolute; top: -54px; left: 50%; transform: translateX(-50%);
      background: #FFFFFF; border: 2.5px solid #E11D48; color: #9F1239;
      padding: 7px 26px; border-radius: 999px;
      font-size: 24px; font-weight: 800;
      white-space: nowrap;
      box-shadow: 0 6px 16px rgba(225,29,72,0.16);
    }
    .resize-box {
      border: 5px solid #E11D48;
      border-radius: 18px;
      margin: 8px 14px 4px;
      padding: 6px 4px 6px;
      position: relative;
      background: ${T.imeBg};
    }
    .handle-top, .handle-bot {
      position: absolute; left: 50%; transform: translateX(-50%);
      width: 58px; height: 22px; border-radius: 999px;
      background: #E11D48; color: #FFFFFF; font-size: 16px;
      display: flex; align-items: center; justify-content: center; font-weight: 900;
    }
    .handle-top { top: -13px; }
    .handle-bot { bottom: -13px; }
    .handle-l, .handle-r {
      position: absolute; top: 50%; transform: translateY(-50%);
      width: 20px; height: 58px; border-radius: 999px;
      background: #E11D48; color: #FFFFFF; font-size: 15px;
      display: flex; align-items: center; justify-content: center; font-weight: 900;
    }
    .handle-l { left: -12px; }
    .handle-r { right: -12px; }
    .handle-c {
      position: absolute; top: 50%; left: 50%; transform: translate(-50%, -50%);
      width: 64px; height: 64px; border-radius: 50%;
      background: #E11D48; border: 4px solid #FFFFFF; color: #FFFFFF;
      display: flex; align-items: center; justify-content: center;
      font-size: 30px; font-weight: 900;
      box-shadow: 0 8px 20px rgba(225,29,72,0.35);
    }
    .bot-note {
      text-align: center; padding: 14px 0 18px; font-size: 22px;
      font-weight: 700; color: #9F1239;
    }
  `,
  bodyHtml: phoneShell(`
    <div class="set-wrap">
      <div class="set-head">
        <div class="set-brand">
          ${zenSealSvg(58)}
          <div>
            <div class="set-brand-t">鍵盤漫遊</div>
            <div class="set-brand-s">外觀與 22 款主題色系</div>
          </div>
        </div>
        <div class="armor-pill">離線裝甲運作中</div>
      </div>
      <div class="set-card">
        <div class="set-ctitle">22 款 WCAG 高對比深淺主題</div>
        <div class="theme-grid">
          <div class="tchip" style="background:#DDF3EF;border-color:#0F766E;color:#0F5E57;">海鹽薄荷 ✓</div>
          <div class="tchip" style="background:#0D1615;color:#ECF6F4;">深海靜青</div>
          <div class="tchip" style="background:#F7F6F2;border-color:#E4E0D6;color:#1C1917;">柔白護眼</div>
          <div class="tchip" style="background:#F4F7F2;border-color:#D7E2D2;color:#1B2619;">京都抹茶</div>
          <div class="tchip" style="background:#FFF6F8;border-color:#F3DCE3;color:#3A1C26;">櫻花奶霜</div>
          <div class="tchip" style="background:#F5FAFC;border-color:#D9E8F0;color:#0C2233;">晴空石鍵</div>
          <div class="tchip" style="background:#0B1320;color:#EDF2FA;">午夜藏青</div>
          <div class="tchip" style="background:#000000;color:#F8FAFC;">OLED 純黑</div>
        </div>
      </div>
      <div class="set-card" style="display:flex;align-items:center;justify-content:space-between;">
        <div>
          <div style="font-size:26px;font-weight:800;color:${T.appText};">即時現場拖拉調整模式</div>
          <div style="font-size:21px;color:${T.appText2};margin-top:4px;">數值自動浮於框上方，手指完全不遮擋</div>
        </div>
        <div style="background:${T.accentBg};color:#FFFFFF;padding:12px 26px;border-radius:14px;font-size:24px;font-weight:800;">完成 ✓</div>
      </div>
    </div>
    <div class="ime-wrap" style="padding-top:16px;">
      <div class="resize-pill">高度 108% · 抬高 14dp</div>
      <div class="resize-box">
        <div class="handle-top">≡</div>
        <div class="handle-bot">≡</div>
        <div class="handle-l">‖</div>
        <div class="handle-r">‖</div>
        <div class="handle-c">✥</div>
        <div class="kb-body" style="padding:10px 8px;">${daqianRows()}</div>
      </div>
      <div class="bot-note">↕ 底部防誤觸抬高區（14 dp）</div>
    </div>
  `),
});

// 7. Screenshot 06 — Privacy Armor & Security Overview (100% LIGHT Breeze Mint!)
const shot06 = screenPage({
  pill: "銀行金庫級 ＋ 抗量子資安",
  title: "鍵盤物理零聯網 ＆ 本地加密",
  sub: "三進程隔離、SQLCipher AES-256 個人字典與抗量子雙簽章核驗",
  extraCss: `
    .sec-wrap { padding: 14px 32px 28px; flex: 1; display: flex; flex-direction: column; gap: 22px; }
    .sec-head { display: flex; align-items: center; gap: 16px; margin-bottom: 6px; }
    .sec-t { font-size: 36px; font-weight: 900; color: ${T.appText}; }
    .sec-s { font-size: 22px; color: ${T.accentBg}; font-weight: 700; margin-top: 2px; }
    .sec-card {
      background: #FFFFFF;
      border: 2px solid ${T.appBorder};
      border-radius: 24px;
      padding: 28px 30px;
      box-shadow: 0 4px 16px rgba(18,32,30,0.04);
    }
    .sec-card.hi {
      background: ${T.candPriBg};
      border: 2.5px solid ${T.accentBg};
    }
    .sec-ct {
      font-size: 29px; font-weight: 900; color: ${T.appText};
      margin-bottom: 12px; display: flex; align-items: center; gap: 10px;
    }
    .sec-card.hi .sec-ct { color: ${T.candPriText}; }
    .sec-p { font-size: 24px; color: ${T.appText2}; line-height: 1.56; font-weight: 500; }
    .sec-card.hi .sec-p { color: #0F4D47; }
    .sec-stats {
      margin-top: auto;
      display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px;
    }
    .stat-tile {
      background: #FFFFFF;
      border: 2px solid #D0E3DC;
      border-radius: 20px;
      padding: 26px 14px;
      text-align: center;
      box-shadow: 0 4px 14px rgba(18,32,30,0.04);
    }
    .stat-v { font-size: 36px; font-weight: 900; color: ${T.accentBg}; }
    .stat-l { font-size: 20px; font-weight: 700; color: ${T.appText2}; margin-top: 6px; }
  `,
  bodyHtml: phoneShell(`
    <div class="sec-wrap">
      <div class="sec-head">
        ${zenSealSvg(66)}
        <div>
          <div class="sec-t">鍵盤漫遊 安全總覽</div>
          <div class="sec-s">資料安全第一性原則・100% 離線可用</div>
        </div>
      </div>

      <div class="sec-card hi">
        <div class="sec-ct">
          <svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="#0F766E" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="m9 12 2 2 4-4"/></svg>
          <span>鍵盤本體（:ime）實體 0 聯網</span>
        </div>
        <div class="sec-p">
          • 編譯期強制檢查 0 網路庫、0 廣告 SDK、0 遙測<br/>
          • 支援開機鎖屏 Direct Boot 唯讀打字不變磚<br/>
          • 密碼框 / 銀行 / 行動支付 / 密碼管家自動裝甲
        </div>
      </div>

      <div class="sec-card">
        <div class="sec-ct">
          <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#0F766E" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;"><rect x="3" y="11" width="18" height="11" rx="2" ry="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg>
          <span>SQLCipher AES-256 個人字典 ＆ 換機備份</span>
        </div>
        <div class="sec-p">
          硬體 StrongBox / TEE 金鑰保護，絕不產生明文快照。<br/>
          換機匯出 .keyboardwanderbak 採 Argon2id + XChaCha20-Poly1305 端對端加密，零雲端帳號。
        </div>
      </div>

      <div class="sec-card">
        <div class="sec-ct">
          <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#0F766E" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;"><path d="M12 2 4 6v6c0 5.5 3.4 10.6 8 12 4.6-1.4 8-6.5 8-12V6l-8-4z"/><circle cx="12" cy="11" r="2.2"/><path d="M12 13.2V16"/></svg>
          <span>抗量子雙簽章 ＋ 512-bit 雜湊核驗</span>
        </div>
        <div class="sec-p">
          BLAKE3-512 ＋ SHA-512 完整性校驗<br/>
          Ed25519 ＋ NIST FIPS 204 ML-DSA-65 混合驗簽
        </div>
      </div>

      <div class="sec-card" style="display:flex;align-items:center;justify-content:space-between;">
        <div>
          <div style="font-size:27px;font-weight:800;color:${T.appText};">關於與開放原始碼授權</div>
          <div style="font-size:22px;color:${T.appText2};margin-top:4px;">完整版權宣告與授權全文離線內建</div>
        </div>
        <div style="font-size:25px;font-weight:900;color:${T.accentBg};">已內建 ✓</div>
      </div>

      <div class="sec-stats">
        <div class="stat-tile"><div class="stat-v">0 連線</div><div class="stat-l">鍵盤外網流量</div></div>
        <div class="stat-tile"><div class="stat-v">0 KB</div><div class="stat-l">詞庫髒頁佔用</div></div>
        <div class="stat-tile"><div class="stat-v">16 KB</div><div class="stat-l">Android 17 對齊</div></div>
      </div>
    </div>
  `),
});

// 8. Screenshot 07 — Offline Live Translate & Glide (Light Breeze Mint)
const qwerty = [
  ["q","w","e","r","t","y","u","i","o","p"],
  ["a","s","d","f","g","h","j","k","l"],
  ["⇧","z","x","c","v","b","n","m","⌫"],
];
const shot07 = screenPage({
  pill: "免網路即時翻譯・中英滑行",
  title: "離線雙語即時譯 ＆ 滑行連打",
  sub: "邊打字邊離線翻譯成多國語言，注音與英文皆可一筆滑出整字",
  extraCss: `
    .tx-bar {
      margin: 10px 12px 6px;
      padding: 14px 18px;
      border-radius: 18px;
      background: ${T.candPriBg};
      border: 2px solid #8CD0C4;
      display: flex; align-items: center; justify-content: space-between;
    }
    .tx-label { font-size: 20px; font-weight: 800; color: ${T.accentBg}; }
    .tx-out { font-size: 28px; font-weight: 800; color: ${T.appText}; margin-top: 2px; }
    .tx-btn {
      background: ${T.accentBg}; color: #FFFFFF;
      padding: 12px 22px; border-radius: 14px;
      font-size: 24px; font-weight: 800;
      white-space: nowrap;
    }
    .glide-svg {
      position: absolute; inset: 0; pointer-events: none;
    }
  `,
  bodyHtml: phoneShell(`
    <div class="chat-area">
      <div class="bubble in">Excuse me, what time does the last train to Taipei depart?</div>
      <div class="bubble out">最後一班開往台北的列車晚上十點半發車，請往 2 號月台。</div>
      <div class="bubble out">The last train to Taipei departs at 10:30 PM, please go to Platform 2.</div>
    </div>
    <div class="input-bar">
      <div class="input-text"><span class="composing-u">請往 2 號月台</span></div>
      <div class="send-btn">➤</div>
    </div>
    <div class="ime-wrap">
      ${imeToolbar("tx")}
      <div class="tx-bar">
        <div>
          <div class="tx-label">繁體中文 → English（純離線）</div>
          <div class="tx-out">Please go to Platform 2</div>
        </div>
        <div class="tx-btn">譯文上字</div>
      </div>
      <div class="kb-body" style="position:relative;">
        ${qwerty
          .map(
            (r, ri) =>
              `<div class="kb-row" style="${ri === 1 ? "padding:0 36px;" : ""}">${r
                .map((c) => {
                  const fn = c === "⇧" || c === "⌫";
                  return `<div class="k ${fn ? "fn" : ""}" style="${fn ? "flex:1.3;" : ""}">${c}</div>`;
                })
                .join("")}</div>`
          )
          .join("")}
        <div class="kb-row">
          <div class="k fn" style="flex:1.3;">中/En</div>
          <div class="k fn" style="flex:1.05;">123</div>
          <div class="k space" style="flex:3.2;">Space</div>
          <div class="k" style="flex:0.85;">.</div>
          <div class="k accent" style="flex:1.45;">↵</div>
        </div>
        <svg class="glide-svg" viewBox="0 0 834 400" fill="none" xmlns="http://www.w3.org/2000/svg">
          <path d="M376 58 L295 58 C200 72, 128 118, 96 154 C190 144, 480 100, 624 58 C606 122, 586 196, 566 250" stroke="#5EEAD4" stroke-width="20" stroke-linecap="round" stroke-linejoin="round" opacity="0.52"/>
          <path d="M376 58 L295 58 C200 72, 128 118, 96 154 C190 144, 480 100, 624 58 C606 122, 586 196, 566 250" stroke="#0F766E" stroke-width="9" stroke-linecap="round" stroke-linejoin="round"/>
          <circle cx="376" cy="58" r="10" fill="#0F766E" opacity="0.88"/>
          <circle cx="566" cy="250" r="8" fill="#0F766E"/>
        </svg>
      </div>
    </div>
  `, "100% 本機神經翻譯・飛航模式也能即時溝通"),
});

const jobs = [
  { name: "play-feature-graphic-1024x500.png", out: path.join(STORE_DIR, "play-feature-graphic-1024x500.png"), w: 1024, h: 500, html: featureHtml },
  { name: "01-zhuyin-shorthand.png", out: path.join(SHOTS_DIR, "01-zhuyin-shorthand.png"), w: 1080, h: 1920, html: shot01 },
  { name: "02-eight-way-flick.png", out: path.join(SHOTS_DIR, "02-eight-way-flick.png"), w: 1080, h: 1920, html: shot02 },
  { name: "03-offline-voice.png", out: path.join(SHOTS_DIR, "03-offline-voice.png"), w: 1080, h: 1920, html: shot03 },
  { name: "04-fullscreen-handwriting.png", out: path.join(SHOTS_DIR, "04-fullscreen-handwriting.png"), w: 1080, h: 1920, html: shot04 },
  { name: "05-themes-and-resize.png", out: path.join(SHOTS_DIR, "05-themes-and-resize.png"), w: 1080, h: 1920, html: shot05 },
  { name: "06-privacy-armor.png", out: path.join(SHOTS_DIR, "06-privacy-armor.png"), w: 1080, h: 1920, html: shot06 },
  { name: "07-offline-translate-glide.png", out: path.join(SHOTS_DIR, "07-offline-translate-glide.png"), w: 1080, h: 1920, html: shot07 },
];

const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "kw-store-assets-"));
try {
  for (const job of jobs) {
    const htmlPath = path.join(tmpDir, `${job.name}.html`);
    fs.writeFileSync(htmlPath, job.html, "utf8");
    const fileUrl = `file:///${htmlPath.replace(/\\/g, "/")}`;
    execFileSync(
      BROWSER,
      [
        "--headless=new",
        "--disable-gpu",
        "--no-sandbox",
        "--hide-scrollbars",
        "--force-device-scale-factor=1",
        `--window-size=${job.w},${job.h}`,
        `--screenshot=${job.out}`,
        fileUrl,
      ],
      { stdio: "pipe" }
    );
    const sz = fs.statSync(job.out).size;
    console.log(`[OK] ${job.name} (${job.w}x${job.h}, ${sz} bytes)`);
    if (job.out.startsWith(SHOTS_DIR)) {
      fs.copyFileSync(job.out, path.join(WEB_SHOTS_DIR, job.name));
    }
  }
} finally {
  fs.rmSync(tmpDir, { recursive: true, force: true });
}
