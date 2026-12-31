import { execFile } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { promisify } from "node:util";
import { LOCALES, CUSTOM_LOCALES } from "./store_assets_i18n.mjs";

const execFileAsync = promisify(execFile);

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const STORE_DIR = path.join(ROOT, "store-assets");
const SHOTS_DIR = path.join(STORE_DIR, "screenshots");
const I18N_STORE_DIR = path.join(STORE_DIR, "i18n");
const CUSTOM_STORE_DIR = path.join(STORE_DIR, "custom");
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

// Parse optional --langs zh-tw,en,...
let selectedSlugs = null;
for (let i = 2; i < process.argv.length; i++) {
  if (process.argv[i] === "--langs" && process.argv[i + 1]) {
    selectedSlugs = new Set(
      process.argv[i + 1]
        .split(",")
        .map((s) => s.trim().toLowerCase())
        .filter(Boolean)
    );
    i++;
  } else if (process.argv[i].startsWith("--langs=")) {
    selectedSlugs = new Set(
      process.argv[i]
        .slice("--langs=".length)
        .split(",")
        .map((s) => s.trim().toLowerCase())
        .filter(Boolean)
    );
  }
}

const ALL_TARGETS = [
  ...LOCALES.map((loc) => ({ ...loc, isCustom: false })),
  ...CUSTOM_LOCALES.map((loc) => ({ ...loc, isCustom: true })),
];

const TARGET_LOCALES = selectedSlugs
  ? ALL_TARGETS.filter((loc) => selectedSlugs.has(loc.slug))
  : ALL_TARGETS;

if (TARGET_LOCALES.length === 0) {
  throw new Error("No matching locales selected. Valid slugs: " + ALL_TARGETS.map((l) => l.slug).join(", "));
}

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
  coral: "#E11D48",
};

function esc(value) {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

function baseCss(fontFamily) {
  return `
* { box-sizing: border-box; margin: 0; padding: 0; }
html, body {
  overflow: hidden;
  font-family: ${fontFamily};
  -webkit-font-smoothing: antialiased;
  color: ${T.appText};
}
`;
}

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
      ${subtitle ? `<div class="screen-note">${esc(subtitle)}</div>` : ""}
      ${innerHtml}
    </div>
  </div>`;
}

function screenPage(loc, { pill, title, sub, bodyHtml, extraCss = "" }) {
  return `<!doctype html><html lang="${esc(loc.htmlLang)}" class="${esc(loc.scriptClass)}"><head><meta charset="utf-8"/><style>
  ${baseCss(loc.fontFamily)}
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
    font-size: 27px;
    font-weight: 700;
    color: #0F5E57;
    box-shadow: 0 4px 12px rgba(18,32,30,0.05);
    max-width: 920px;
    text-align: center;
  }
  .pill-dot {
    width: 12px; height: 12px; border-radius: 50%; background: #0F766E; flex-shrink: 0;
  }
  h1 {
    margin-top: 26px;
    font-size: 58px;
    font-weight: 900;
    letter-spacing: -0.02em;
    color: ${T.appText};
    text-align: center;
    line-height: 1.18;
    max-width: 920px;
  }
  .sub {
    margin-top: 14px;
    font-size: 29px;
    font-weight: 500;
    color: ${T.appText2};
    text-align: center;
    line-height: 1.38;
    max-width: 910px;
  }
  /* Responsive tuning for longer Latin / Thai / SEA / Cyrillic scripts */
  html.locale-latin .pill { font-size: 23px; padding: 10px 24px; }
  html.locale-latin h1 { font-size: 50px; letter-spacing: -0.025em; }
  html.locale-latin .sub { font-size: 25px; line-height: 1.36; }
  html.locale-th .pill { font-size: 24px; padding: 10px 24px; }
  html.locale-th h1 { font-size: 51px; line-height: 1.24; }
  html.locale-th .sub { font-size: 25px; line-height: 1.44; }
  html.locale-ru h1 { font-size: 46px; }
  html.locale-ru .sub { font-size: 24px; }
  html.locale-sea .pill { font-size: 21px; padding: 9px 22px; }
  html.locale-sea h1 { font-size: 44px; line-height: 1.32; }
  html.locale-sea .sub { font-size: 22px; line-height: 1.48; }
  .phone-frame {
    margin-top: 40px;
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
    padding: 8px 18px 12px;
  }
  .chat-area {
    flex: 1;
    padding: 12px 30px 20px;
    display: flex;
    flex-direction: column;
    gap: 18px;
    overflow: hidden;
  }
  .bubble {
    max-width: 86%;
    padding: 18px 24px;
    border-radius: 26px;
    font-size: 29px;
    line-height: 1.44;
    font-weight: 500;
  }
  html.locale-latin .bubble { font-size: 25px; line-height: 1.4; }
  html.locale-th .bubble { font-size: 25px; line-height: 1.5; }
  html.locale-sea .bubble { font-size: 23px; line-height: 1.54; }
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
    margin: 0 26px 20px;
    height: 90px;
    background: #FFFFFF;
    border: 2.2px solid #CDE2DC;
    border-radius: 45px;
    padding: 0 16px 0 32px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    box-shadow: 0 4px 14px rgba(15, 118, 110, 0.06);
  }
  .input-bar.with-reading {
    margin-bottom: 56px;
  }
  .input-text {
    font-size: 30px;
    color: ${T.appText};
    font-weight: 500;
    display: flex;
    align-items: center;
    gap: 4px;
    overflow: hidden;
    white-space: nowrap;
  }
  html.locale-latin .input-text { font-size: 25px; }
  html.locale-th .input-text { font-size: 25px; }
  html.locale-sea .input-text { font-size: 23px; }
  .composing-u {
    border-bottom: 4px solid ${T.accentBg};
    padding-bottom: 2px;
    font-weight: 700;
    color: ${T.candPriText};
  }
  .send-btn {
    width: 62px; height: 62px; border-radius: 50%;
    background: ${T.accentBg};
    display: flex; align-items: center; justify-content: center;
    color: #FFFFFF;
    font-size: 28px; font-weight: 900; flex-shrink: 0;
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
    font-size: 25px;
    font-weight: 800;
    color: ${T.accentBg};
    letter-spacing: 2px;
    box-shadow: 0 -4px 12px rgba(18,32,30,0.06);
    white-space: nowrap;
  }
  html.locale-latin .reading-pill { letter-spacing: 0.5px; font-size: 23px; }
  .ime-toolbar {
    height: 74px;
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
    font-size: 23px; font-weight: 800;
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
    font-size: 24px; font-weight: 700;
    display: flex; align-items: center; justify-content: center;
  }
  .cand-bar {
    height: 74px;
    background: ${T.imeCand};
    border-bottom: 1.5px solid #D8E7E2;
    padding: 0 14px;
    display: flex;
    align-items: center;
    gap: 10px;
    overflow: hidden;
  }
  .cand {
    padding: 9px 18px;
    border-radius: 14px;
    font-size: 26px;
    font-weight: 700;
    color: ${T.appText};
    background: #F2F8F6;
    border: 1.5px solid #DCEBE6;
    white-space: nowrap;
  }
  html.locale-latin .cand { font-size: 22px; padding: 9px 15px; }
  html.locale-th .cand { font-size: 23px; padding: 8px 16px; }
  html.locale-sea .cand { font-size: 21px; padding: 8px 14px; }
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
    gap: 7px;
  }
  .k {
    flex: 1;
    height: 84px;
    border-radius: 14px;
    background: ${T.keyBg};
    box-shadow: 0 3px 0 ${T.keyShadow};
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 33px;
    font-weight: 700;
    color: ${T.keyMain};
    position: relative;
    min-width: 0;
  }
  .k .sub-k {
    position: absolute;
    right: 6px; top: 4px;
    font-size: 16px;
    font-weight: 600;
    color: ${T.keySub};
  }
  .k.kana {
    height: 108px;
    font-size: 38px;
    flex-direction: column;
  }
  .k.kana .flick-hints {
    position: absolute;
    inset: 4px 6px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-size: 15px;
    color: ${T.keySub};
    font-weight: 600;
    pointer-events: none;
  }
  .k.kana .flick-top {
    position: absolute;
    top: 4px; left: 50%; transform: translateX(-50%);
    font-size: 15px; color: ${T.keySub}; font-weight: 600;
  }
  .k.kana .flick-bot {
    position: absolute;
    bottom: 4px; left: 50%; transform: translateX(-50%);
    font-size: 15px; color: ${T.keySub}; font-weight: 600;
  }
  .k.fn {
    background: ${T.fnBg};
    box-shadow: 0 3px 0 #B6CFC8;
    font-size: 24px;
    font-weight: 800;
  }
  .k.fn.kana-fn {
    height: 108px;
    font-size: 23px;
  }
  .k.accent {
    background: ${T.accentBg};
    box-shadow: 0 3px 0 #0A524C;
    color: ${T.accentText};
    font-size: 30px;
  }
  .k.space {
    font-size: 23px;
    font-weight: 700;
    color: ${T.appText2};
  }
  .k.th-key {
    font-size: 28px;
    height: 82px;
  }
  .k.th-key .sub-k {
    font-size: 14px;
    right: 4px; top: 3px;
  }
  .k.ru-key {
    font-size: 27px;
    height: 82px;
  }
  .k.ru-key .sub-k {
    font-size: 14px;
    right: 4px; top: 3px;
  }
  .k.sea4-key {
    font-size: 24px;
    height: 68px;
  }
  .k.sea4-key .sub-k {
    font-size: 13px;
    right: 3px; top: 2px;
  }
  ${extraCss}
  </style></head><body>
    <div class="frame">
      <div class="pill"><span class="pill-dot"></span><span>${esc(pill)}</span></div>
      <h1>${esc(title)}</h1>
      <div class="sub">${esc(sub)}</div>
      ${bodyHtml}
    </div>
  </body></html>`;
}

function bottomRow({ toggleLabel, toggleBadge = "", spaceLabel, highlight123 = false, comma = ",", period = ".", extraFn = "" }) {
  const hi123 = highlight123
    ? `background:${T.candPriBg};border:2.5px solid ${T.accentBg};color:${T.candPriText};`
    : "";
  const badgeHtml = toggleBadge
    ? `<span class="sub-k" style="color:${T.accentBg};font-weight:800;">${esc(toggleBadge)}</span>`
    : "";
  return `<div class="kb-row">
    <div class="k fn" style="flex:1.35;">${esc(toggleLabel)}${badgeHtml}</div>
    <div class="k fn" style="flex:1.05;${hi123}">123</div>
    <div class="k" style="flex:0.75;">${esc(comma)}</div>
    <div class="k space" style="flex:3.1;">${esc(spaceLabel)}</div>
    <div class="k" style="flex:0.75;">${esc(period)}</div>
    ${extraFn}
    <div class="k accent" style="flex:1.35;">↵</div>
  </div>`;
}

function renderKeyRows(rows, { padMid = false, keyClass = "" } = {}) {
  return rows
    .map((r, ri) => {
      const style = padMid && ri === 1 ? ' style="padding:0 34px;"' : "";
      const keys = r
        .map((cell) => {
          const [m, s = "", flex = ""] = Array.isArray(cell) ? cell : [cell, "", ""];
          const isFn = m === "⇧" || m === "⌫";
          const cls = `k ${keyClass} ${isFn ? "fn" : ""}`.trim();
          const fStyle = flex ? ` style="flex:${flex};"` : isFn ? ' style="flex:1.35;"' : "";
          const sub = s ? `<span class="sub-k">${esc(s)}</span>` : "";
          return `<div class="${cls}"${fStyle}>${esc(m)}${sub}</div>`;
        })
        .join("");
      return `<div class="kb-row"${style}>${keys}</div>`;
    })
    .join("");
}

function renderKeyboard(kind, { highlight123 = false, toggleLabel = "中/En", toggleBadge = "", spaceLabel = "Space" } = {}) {
  if (kind === "daqian") {
    const rows = [
      [["ㄅ","1"],["ㄉ","2"],["ˇ","3"],["ˋ","4"],["ㄓ","5"],["ˊ","6"],["˙","7"],["ㄚ","8"],["ㄞ","9"],["ㄢ","0"]],
      [["ㄆ","@"],["ㄊ","#"],["ㄍ","$"],["ㄐ","%"],["ㄔ","&"],["ㄗ","*"],["ㄧ","-"],["ㄛ","+"],["ㄟ","("],["ㄣ",")"]],
      [["ㄇ","!"],["ㄋ","?"],["ㄎ",":"],["ㄑ",";"],["ㄕ","/"],["ㄘ","~"],["ㄨ","\""],["ㄜ","'"],["ㄠ","."],["ㄤ","="]],
      [["ㄈ",""],["ㄌ",""],["ㄏ",""],["ㄒ",""],["ㄖ",""],["ㄙ",""],["ㄩ",""],["ㄝ",","],["ㄡ","."],["ㄥ","?"]],
    ];
    return (
      renderKeyRows(rows) +
      `<div class="kb-row">
        <div class="k fn" style="flex:1.28;">${esc(toggleLabel)}<span class="sub-k" style="color:${T.accentBg};font-weight:800;">${esc(toggleBadge)}</span></div>
        <div class="k fn" style="flex:1.05;${highlight123 ? `background:${T.candPriBg};border:2.5px solid ${T.accentBg};color:${T.candPriText};` : ""}">123</div>
        <div class="k" style="flex:0.78;">，</div>
        <div class="k space" style="flex:2.9;">${esc(spaceLabel)}</div>
        <div class="k" style="flex:0.78;">。</div>
        <div class="k fn" style="flex:0.82;">兒</div>
        <div class="k fn" style="flex:1.12;">⌫</div>
        <div class="k accent" style="flex:1.3;">↵</div>
      </div>`
    );
  }

  if (kind === "pinyin" || kind === "en_qwerty") {
    const rows = [
      [["q","1"],["w","2"],["e","3"],["r","4"],["t","5"],["y","6"],["u","7"],["i","8"],["o","9"],["p","0"]],
      [["a",""],["s",""],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""]],
      [["⇧",""],["z",""],["x",""],["c",""],["v",""],["b",""],["n",""],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({
        toggleLabel,
        toggleBadge,
        spaceLabel,
        highlight123,
        comma: kind === "pinyin" ? "，" : ",",
        period: kind === "pinyin" ? "。" : ".",
      })
    );
  }

  if (kind === "vi_telex") {
    const rows = [
      [["q","1"],["w","ơ"],["e","ê"],["r","4"],["t","5"],["y","6"],["u","ư"],["i","8"],["o","ô"],["p","0"]],
      [["a","â"],["s","´"],["d","đ"],["f","`"],["g",""],["h",""],["j","."],["k",""],["l",""]],
      [["⇧",""],["z",""],["x","~"],["c",""],["v",""],["b",""],["n",""],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "fr_azerty") {
    const rows = [
      [["a","à"],["z","2"],["e","é"],["r","4"],["t","5"],["y","6"],["u","ù"],["i","î"],["o","ô"],["p","0"]],
      [["q",""],["s",""],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""],["m",""]],
      [["⇧",""],["w",""],["x",""],["c","ç"],["v",""],["b",""],["n",""],["'",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "de_qwertz") {
    const rows = [
      [["q","1"],["w","2"],["e","€"],["r","4"],["t","5"],["z","6"],["u","ü"],["i","8"],["o","ö"],["p","0"]],
      [["a","ä"],["s","ß"],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""]],
      [["⇧",""],["y",""],["x",""],["c",""],["v",""],["b",""],["n",""],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "stroke_5") {
    const hi123 = highlight123
      ? `background:${T.candPriBg};border:2.5px solid ${T.accentBg};color:${T.candPriText};`
      : "";
    const badgeHtml = toggleBadge
      ? `<span class="sub-k" style="color:${T.accentBg};font-weight:800;">${esc(toggleBadge)}</span>`
      : "";
    return `
      <div class="kb-row">
        <div class="k" style="flex:0.90;">？</div>
        <div class="k" style="flex:1.38;">一<span class="sub-k">橫</span></div>
        <div class="k" style="flex:1.38;">丨<span class="sub-k">豎</span></div>
        <div class="k" style="flex:1.38;">丿<span class="sub-k">撇</span></div>
        <div class="k fn" style="flex:1.18;">⌫</div>
      </div>
      <div class="kb-row">
        <div class="k" style="flex:0.90;">！</div>
        <div class="k" style="flex:1.38;">丶<span class="sub-k">捺</span></div>
        <div class="k" style="flex:1.38;">┐<span class="sub-k">折</span></div>
        <div class="k" style="flex:1.38;font-size:27px;">通配<span class="sub-k">萬用</span></div>
        <div class="k fn" style="flex:1.18;">清空</div>
      </div>
      <div class="kb-row">
        <div class="k" style="flex:0.90;">…</div>
        <div class="k fn" style="flex:1.38;">分詞</div>
        <div class="k" style="flex:1.38;">，</div>
        <div class="k" style="flex:1.38;">；</div>
        <div class="k" style="flex:1.18;">@</div>
      </div>
      <div class="kb-row">
        <div class="k fn" style="flex:1.16;">${esc(toggleLabel)}${badgeHtml}</div>
        <div class="k fn" style="flex:1.10;${hi123}">123</div>
        <div class="k" style="flex:0.82;">：</div>
        <div class="k space" style="flex:2.15;">${esc(spaceLabel)}</div>
        <div class="k" style="flex:0.82;">。</div>
        <div class="k fn" style="flex:0.95;">中排</div>
        <div class="k accent" style="flex:1.45;">↵</div>
      </div>`;
  }

  if (kind === "es_qwerty") {
    const rows = [
      [["q","1"],["w","2"],["e","é"],["r","4"],["t","5"],["y","6"],["u","ú"],["i","í"],["o","ó"],["p","0"]],
      [["a","á"],["s",""],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""],["ñ",""]],
      [["⇧",""],["z",""],["x",""],["c",""],["v",""],["b",""],["n","ñ"],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "pt_qwerty") {
    const rows = [
      [["q","1"],["w","2"],["e","é"],["r","4"],["t","5"],["y","6"],["u","ú"],["i","í"],["o","ó"],["p","0"]],
      [["a","á"],["s",""],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""]],
      [["⇧",""],["z",""],["x",""],["c","ç"],["v",""],["b",""],["n",""],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "it_qwerty") {
    const rows = [
      [["q","1"],["w","2"],["e","è"],["r","4"],["t","5"],["y","6"],["u","ù"],["i","ì"],["o","ò"],["p","0"]],
      [["a","à"],["s",""],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""]],
      [["⇧",""],["z",""],["x",""],["c",""],["v",""],["b",""],["n",""],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "ru_jcuken") {
    const rows = [
      [["й","1"],["ц","2"],["у","3"],["к","4"],["е","ё"],["н","6"],["г","7"],["ш","8"],["щ","9"],["з","0"],["х",""]],
      [["ф",""],["ы",""],["в",""],["а",""],["п",""],["р",""],["о",""],["л",""],["д",""],["ж",""],["э",""]],
      [["⇧","","1.25"],["я",""],["ч",""],["с",""],["м",""],["и",""],["т",""],["ь","ъ"],["б",""],["ю",""],["⌫","","1.25"]],
    ];
    return (
      renderKeyRows(rows, { keyClass: "ru-key" }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "id_ms_qwerty") {
    const rows = [
      [["q","1"],["w","2"],["e","é"],["r","4"],["t","5"],["y","6"],["u","7"],["i","8"],["o","9"],["p","0"]],
      [["a",""],["s",""],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""]],
      [["⇧",""],["z",""],["x",""],["c",""],["v",""],["b",""],["n",""],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "fil_qwerty") {
    const rows = [
      [["q","1"],["w","2"],["e","é"],["r","4"],["t","5"],["y","6"],["u","ú"],["i","í"],["o","ó"],["p","0"]],
      [["a","á"],["s",""],["d",""],["f",""],["g",""],["h",""],["j",""],["k",""],["l",""]],
      [["⇧",""],["z",""],["x",""],["c",""],["v",""],["b",""],["n","ñ"],["m",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "my_unicode") {
    const rows = [
      [["၁","ဍ"],["၂","ဎ"],["၃","ဋ"],["၄","ဌ"],["၅","၌"],["၆","၍"],["၇","၎"],["၈","၏"],["၉","ဃ"],["၀","ဠ"],["ဟ","ဿ"]],
      [["ဆ","ဈ"],["တ","ဉ"],["န","ဣ"],["မ","ဤ"],["အ","ဥ"],["ပ","ဦ"],["က","ဧ"],["င","ဩ"],["သ","ဪ"],["စ","ဏ"]],
      [["ေ","ဗ"],["ျ","ှ"],["ိ","ီ"],["်","္"],["ာ","ါ"],["့","ံ"],["ြ","ဲ"],["ု","ွ"],["ူ","ဂ"],["း","ဇ"],["ဒ","ဓ"]],
      [["⇧","","1.25"],["ဖ","("],["ထ",")"],["ခ","?"],["လ","\""],["ဘ","'"],["ည","-"],["ရ","/"],["ယ",":"],["ဝ","!"],["⌫","","1.25"]],
    ];
    return (
      renderKeyRows(rows, { keyClass: "sea4-key" }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123, comma: "၊", period: "။" })
    );
  }

  if (kind === "km_nida") {
    const rows = [
      [["១","ឦ"],["២","ៗ"],["៣","ឧ"],["៤","៛"],["៥","ឪ"],["៦","៍"],["៧","័"],["៨","៏"],["៩","ឯ"],["០","ឱ"],["ឥ","ឫ"]],
      [["ឆ","ឈ"],["ឹ","ឺ"],["េ","ែ"],["រ","ឬ"],["ត","ទ"],["យ","ួ"],["ុ","ូ"],["ិ","ី"],["ោ","ៅ"],["ផ","ភ"],["ៀ","ឿ"]],
      [["ា","ៃ"],["ស","ឌ"],["ដ","ឭ"],["ថ","ធ"],["ង","អ"],["ហ","ះ"],["្","ញ"],["ក","គ"],["ល","ឡ"],["ើ","៉"],["់","៊"]],
      [["⇧","","1.25"],["ឋ","ឍ"],["ខ","ឃ"],["ច","ជ"],["វ","ព"],["ប","ណ"],["ន","៌"],["ម","?"],["ំ","("],["ៈ",")"],["⌫","","1.25"]],
    ];
    return (
      renderKeyRows(rows, { keyClass: "sea4-key" }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123, comma: "។", period: "៕" })
    );
  }

  if (kind === "lo_standard") {
    const rows = [
      [["ຢ","໑"],["ຟ","໒"],["ໂ","໓"],["ຖ","໔"],["ຸ","໌"],["ູ","ຼ"],["ຄ","໕"],["ຕ","໖"],["ຈ","໗"],["ຂ","໘"],["ຊ","໙"],["ໍ","໐"]],
      [["ໆ","ໜ"],["ໄ","ໝ"],["ຳ","\""],["ພ","₭"],["ະ","%"],["ິ","ຶ"],["ີ","ື"],["ຮ","ຣ"],["ນ","("],["ຍ",")"],["ບ","ຯ"]],
      [["ຫ","໊"],["ກ","໋"],["ດ","ົ"],["ເ","ຽ"],["້","!"],["່","?"],["າ","-"],["ສ","/"],["ວ",":"],["ງ",";"],["ລ","'"]],
      [["⇧","","1.25"],["ຜ","+"],["ປ","="],["ແ","*"],["ອ","@"],["ັ","#"],["ທ","$"],["ມ","_"],["ໃ","["],["ຝ","]"],["⌫","","1.25"]],
    ];
    return (
      renderKeyRows(rows, { keyClass: "sea4-key" }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123, comma: ",", period: "." })
    );
  }

  if (kind === "ko_2set") {
    const rows = [
      [["ㅂ","ㅃ"],["ㅈ","ㅉ"],["ㄷ","ㄸ"],["ㄱ","ㄲ"],["ㅅ","ㅆ"],["ㅛ",""],["ㅕ",""],["ㅑ",""],["ㅐ","ㅒ"],["ㅔ","ㅖ"]],
      [["ㅁ",""],["ㄴ",""],["ㅇ",""],["ㄹ",""],["ㅎ",""],["ㅗ",""],["ㅓ",""],["ㅏ",""],["ㅣ",""]],
      [["⇧",""],["ㅋ",""],["ㅌ",""],["ㅊ",""],["ㅍ",""],["ㅠ",""],["ㅜ",""],["ㅡ",""],["⌫",""]],
    ];
    return (
      renderKeyRows(rows, { padMid: true }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "th_kedmanee") {
    const rows = [
      [["ๆ","๐"],["ไ","\""],["ำ","ฎ"],["พ","ฑ"],["ะ","ธ"],["ั","ํ"],["ี","๊"],["ร","ณ"],["น","ฯ"],["ย","ญ"],["บ","ฐ"],["ล",","]],
      [["ฟ","ฤ"],["ห","ฆ"],["ก","ฏ"],["ด","โ"],["เ","ฌ"],["้","็"],["่","๋"],["า","ษ"],["ส","ศ"],["ว","ซ"],["ง","."]],
      [["⇧","","1.25"],["ผ","("],["ป",")"],["แ","ฉ"],["อ","ฮ"],["ิ","ฺ"],["ื","์"],["ท","?"],["ม","ฒ"],["ใ","ฬ"],["ฝ","ฦ"],["⌫","","1.25"]],
    ];
    return (
      renderKeyRows(rows, { keyClass: "th-key" }) +
      bottomRow({ toggleLabel, spaceLabel, highlight123 })
    );
  }

  if (kind === "ja_12key") {
    const flickKey = (main, l = "", t = "", r = "", b = "") => `
      <div class="k kana">
        ${t ? `<span class="flick-top">${esc(t)}</span>` : ""}
        ${l || r ? `<div class="flick-hints"><span>${esc(l)}</span><span>${esc(r)}</span></div>` : ""}
        <span>${esc(main)}</span>
        ${b ? `<span class="flick-bot">${esc(b)}</span>` : ""}
      </div>`;
    const hi123 = highlight123
      ? `background:${T.candPriBg};border:2.5px solid ${T.accentBg};color:${T.candPriText};`
      : "";
    return `
      <div class="kb-row">
        <div class="k fn kana-fn">←</div>
        ${flickKey("あ", "い", "う", "え", "お")}
        ${flickKey("か", "き", "く", "け", "こ")}
        ${flickKey("さ", "し", "す", "せ", "そ")}
        <div class="k fn kana-fn">⌫</div>
      </div>
      <div class="kb-row">
        <div class="k fn kana-fn">→</div>
        ${flickKey("た", "ち", "つ", "て", "と")}
        ${flickKey("な", "に", "ぬ", "ね", "の")}
        ${flickKey("は", "ひ", "ふ", "へ", "ほ")}
        <div class="k fn kana-fn">${esc(spaceLabel)}</div>
      </div>
      <div class="kb-row">
        <div class="k fn kana-fn">゛゜小</div>
        ${flickKey("ま", "み", "む", "め", "も")}
        ${flickKey("や", "「", "ゆ", "」", "よ")}
        ${flickKey("ら", "り", "る", "れ", "ろ")}
        <div class="k fn kana-fn">^_^</div>
      </div>
      <div class="kb-row">
        <div class="k fn kana-fn">${esc(toggleLabel)}</div>
        <div class="k fn kana-fn" style="${hi123}">123</div>
        ${flickKey("わ", "を", "ん", "ー", "〜")}
        ${flickKey("、", "。", "？", "！", "…")}
        <div class="k accent" style="height:108px;">↵</div>
      </div>`;
  }

  return renderKeyboard("en_qwerty", { highlight123, toggleLabel, spaceLabel });
}

function imeToolbar(loc, active = "lang") {
  return `<div class="ime-toolbar">
    <div class="tb-group">
      <div class="tb-chip ${active === "lang" ? "active" : ""}">${esc(loc.toolbarChip)}</div>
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

function renderFeatureGraphic(loc) {
  const f = loc.feature;
  return `<!doctype html><html lang="${esc(loc.htmlLang)}" class="${esc(loc.scriptClass)}"><head><meta charset="utf-8"/><style>
${baseCss(loc.fontFamily)}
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
  gap: 48px;
  padding: 0 46px;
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
.info { display: flex; flex-direction: column; align-items: flex-start; position: relative; z-index: 1; min-width: 0; }
.badge {
  display: inline-flex; align-items: center; gap: 9px;
  padding: 6px 16px; border-radius: 999px;
  background: #FFFFFF; border: 1.5px solid #CFE4DE;
  font-size: 16px; font-weight: 700; color: #0F5E57;
  white-space: nowrap;
}
.dot { width: 9px; height: 9px; border-radius: 50%; background: #0F766E; flex-shrink: 0; }
.t-main { margin-top: 14px; font-size: 58px; font-weight: 900; color: #12201E; line-height: 1.08; letter-spacing: -0.02em; white-space: nowrap; }
html.locale-latin .t-main { font-size: 52px; }
html.locale-th .t-main { font-size: 52px; }
html.locale-ru .t-main { font-size: 48px; }
html.locale-sea .t-main { font-size: 48px; }
.t-en { margin-top: 8px; font-size: 26px; font-weight: 800; color: #0F766E; letter-spacing: 0.005em; }
html.locale-latin .t-en { font-size: 23px; }
html.locale-th .t-en { font-size: 24px; }
html.locale-ru .t-en { font-size: 21px; }
html.locale-sea .t-en { font-size: 22px; line-height: 1.32; }
.desc { margin-top: 13px; font-size: 18px; font-weight: 500; color: #455D59; line-height: 1.48; }
html.locale-latin .desc { font-size: 17px; }
html.locale-th .desc { font-size: 17px; line-height: 1.54; }
html.locale-ru .desc { font-size: 16px; }
html.locale-sea .desc { font-size: 16px; line-height: 1.56; }
.tags { margin-top: 18px; display: flex; gap: 9px; flex-wrap: wrap; }
.tag {
  padding: 6px 14px; border-radius: 999px;
  background: #FFFFFF; border: 1.5px solid #CBE0DA;
  font-size: 15px; font-weight: 700; color: #12201E;
  white-space: nowrap;
}
html.locale-sea .tag { font-size: 14px; }
.tag.hi {
  background: #DDF3EF; border-color: #9DD3C8; color: #0F5E57;
}
</style></head><body>
  <div class="card">
    <div class="glow"></div>
    <div class="logo-wrap">${zenSealSvg(216)}</div>
    <div class="info">
      <div class="badge"><span class="dot"></span><span>${esc(f.badge)}</span></div>
      <div class="t-main">${esc(f.titleMain)}</div>
      <div class="t-en">${esc(f.titleSub)}</div>
      <div class="desc">${f.descLines.map(esc).join("<br/>")}</div>
      <div class="tags">
        ${f.tags.map((t) => `<span class="tag${t.hi ? " hi" : ""}">${esc(t.text)}</span>`).join("")}
      </div>
    </div>
  </div>
</body></html>`;
}

function renderShot01(loc) {
  const s = loc.shot01;
  return screenPage(loc, {
    pill: s.pill,
    title: s.title,
    sub: s.sub,
    bodyHtml: phoneShell(`
      <div class="chat-area">
        ${s.chat.map((b) => `<div class="bubble ${b.kind}">${esc(b.text)}</div>`).join("")}
      </div>
      <div class="input-bar${s.readingPill ? " with-reading" : ""}">
        <div class="input-text"><span class="composing-u">${esc(s.inputComposing)}</span><span>${esc(s.inputTail)}</span></div>
        <div class="send-btn">➤</div>
      </div>
      <div class="ime-wrap">
        ${s.readingPill ? `<div class="reading-pill">${esc(s.readingPill)}</div>` : ""}
        ${imeToolbar(loc, "lang")}
        <div class="cand-bar">
          ${s.candidates.map((c, idx) => `<div class="cand${idx === 0 ? " pri" : ""}">${esc(c)}</div>`).join("")}
        </div>
        <div class="kb-body">${renderKeyboard(loc.keyboardKind, {
          toggleLabel: loc.toggleLabel,
          toggleBadge: loc.toggleBadge,
          spaceLabel: loc.spaceLabel,
        })}</div>
      </div>
    `, s.screenNote),
  });
}

function renderShot02(loc) {
  const s = loc.shot02;
  const c = s.cells;
  return screenPage(loc, {
    pill: s.pill,
    title: s.title,
    sub: s.sub,
    extraCss: `
      .flick-overlay {
        position: absolute;
        left: 52px; right: 152px; bottom: 112px;
        background: rgba(255,255,255,0.97);
        border: 2.5px solid #0F766E;
        border-radius: 26px;
        padding: 14px;
        display: grid;
        grid-template-columns: repeat(3, 1fr);
        gap: 10px;
        box-shadow: 0 20px 44px rgba(15, 94, 87, 0.22);
      }
      .fcell {
        height: 76px;
        padding: 0 6px;
        border-radius: 16px;
        background: #EEF6F4;
        border: 1.5px solid #CFE3DD;
        display: flex; align-items: center; justify-content: center;
        font-size: 25px; font-weight: 800; color: #12201E;
        white-space: nowrap;
      }
      html.locale-latin .fcell { font-size: 21px; }
      html.locale-th .fcell { font-size: 21px; }
      html.locale-ru .fcell { font-size: 19px; }
      html.locale-sea .fcell { font-size: 19px; }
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
        font-size: 22px;
      }
      html.locale-latin .fcell.dim, html.locale-th .fcell.dim { font-size: 20px; }
      html.locale-ru .fcell.dim, html.locale-sea .fcell.dim { font-size: 18px; }
      .kb-dim { opacity: 0.42; }
    `,
    bodyHtml: phoneShell(`
      <div class="chat-area">
        ${s.chat.map((b) => `<div class="bubble ${b.kind}">${esc(b.text)}</div>`).join("")}
      </div>
      <div class="input-bar">
        <div class="input-text" style="color:#647D78;">${esc(s.inputHint)}</div>
        <div class="send-btn">➤</div>
      </div>
      <div class="ime-wrap">
        ${imeToolbar(loc, "lang")}
        <div class="kb-body kb-dim">${renderKeyboard(loc.keyboardKind, {
          highlight123: true,
          toggleLabel: loc.toggleLabel,
          toggleBadge: loc.toggleBadge,
          spaceLabel: loc.spaceLabel,
        })}</div>
        <div class="flick-overlay">
          <div class="fcell">${esc(c.nw)}</div>
          <div class="fcell">${esc(c.n)}</div>
          <div class="fcell">${esc(c.ne)}</div>
          <div class="fcell">${esc(c.w)}</div>
          <div class="fcell center">${esc(c.center)}</div>
          <div class="fcell active">${esc(c.e)}</div>
          <div class="fcell dim">${esc(c.sw)}</div>
          <div class="fcell">${esc(c.s)}</div>
          <div class="fcell">${esc(c.se)}</div>
        </div>
      </div>
    `, s.screenNote),
  });
}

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

function renderShot03(loc) {
  const s = loc.shot03;
  return screenPage(loc, {
    pill: s.pill,
    title: s.title,
    sub: s.sub,
    extraCss: `
      .voice-bar {
        height: 88px;
        background: ${T.imeToolbar};
        border-bottom: 1.5px solid #D5E5E0;
        padding: 0 16px;
        display: flex;
        align-items: center;
        gap: 10px;
      }
      .v-back { font-size: 36px; font-weight: 700; color: ${T.appText}; padding: 0 4px; }
      .v-pill {
        padding: 8px 14px; border-radius: 999px;
        background: ${T.candPriBg}; border: 1.5px solid #9BD4C9;
        font-size: 21px; font-weight: 800; color: ${T.candPriText};
        white-space: nowrap;
      }
      .v-eng {
        padding: 8px 14px; border-radius: 999px;
        background: ${T.accentBg};
        font-size: 21px; font-weight: 800; color: #FFFFFF;
        white-space: nowrap;
      }
      .v-status {
        flex: 1;
        font-size: 22px; font-weight: 700; color: ${T.appText};
        padding-left: 2px;
        white-space: nowrap;
        overflow: hidden;
      }
      html.locale-latin .v-status { font-size: 19px; }
      html.locale-ru .v-status { font-size: 17px; }
      html.locale-sea .v-status { font-size: 18px; }
      .v-gear {
        width: 50px; height: 48px; border-radius: 14px;
        background: ${T.fnBg}; display: flex; align-items: center; justify-content: center;
        color: ${T.appText}; flex-shrink: 0;
      }
      .v-capsule {
        width: 136px; height: 58px; border-radius: 999px;
        background: #E11D48;
        box-shadow: 0 0 0 6px rgba(225, 29, 72, 0.20), 0 6px 14px rgba(225, 29, 72, 0.28);
        display: flex; align-items: center; justify-content: center;
        flex-shrink: 0;
      }
      .v-grid {
        display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px;
        padding: 14px 12px 10px;
      }
      .v-key {
        height: 76px; border-radius: 14px;
        background: #FFFFFF; box-shadow: 0 3px 0 ${T.keyShadow};
        display: flex; align-items: center; justify-content: center;
        font-size: 28px; font-weight: 700; color: ${T.appText};
      }
      .v-bottom {
        display: flex; gap: 10px; padding: 4px 12px 14px;
      }
      .v-foot {
        text-align: center; font-size: 19px; color: ${T.appText2};
        padding: 0 14px 18px; font-weight: 600;
      }
      html.locale-sea .v-foot { font-size: 17px; }
    `,
    bodyHtml: phoneShell(`
      <div class="chat-area">
        ${s.chat.map((b) => `<div class="bubble ${b.kind}">${esc(b.text)}</div>`).join("")}
      </div>
      <div class="input-bar">
        <div class="input-text"><span class="composing-u">${esc(s.inputComposing)}</span></div>
        <div class="send-btn">➤</div>
      </div>
      <div class="ime-wrap">
        <div class="voice-bar">
          <div class="v-back">‹</div>
          <div class="v-pill">${esc(s.vPill)}</div>
          <div class="v-eng">${esc(s.vEng)}</div>
          <div class="v-status">${esc(s.vStatus)}</div>
          <div class="v-gear"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="${T.appText2}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.604.852.997 1.51 1H21a2 2 0 1 1 0 4h-.09c-.658.003-1.25.396-1.51 1z"/></svg></div>
          <div class="v-capsule">${waveSvg}</div>
        </div>
        <div class="v-grid">
          ${s.vKeys.map((k) => `<div class="v-key">${esc(k)}</div>`).join("")}
        </div>
        <div class="v-bottom">
          <div class="k fn" style="flex:1.15;">${esc(s.kbBtn)}</div>
          <div class="k space" style="flex:2.3;">${esc(s.spaceBtn)}</div>
          <div class="k fn" style="flex:0.95;">⌫</div>
          <div class="k accent" style="flex:1.45;">${esc(s.sendBtn)}</div>
        </div>
        <div class="v-foot">${esc(s.foot)}</div>
      </div>
    `, s.screenNote),
  });
}

function renderShot04(loc) {
  const s = loc.shot04;
  return screenPage(loc, {
    pill: s.pill,
    title: s.title,
    sub: s.sub,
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
        min-width: 126px; height: 86px; padding: 0 10px; border-radius: 16px;
        background: #F2F8F6; border: 1.8px solid #D4E4DF;
        display: flex; flex-direction: column; align-items: center; justify-content: center;
      }
      .hw-card.pri {
        background: ${T.candPriBg}; border: 2.5px solid ${T.accentBg};
      }
      .hw-ch { font-size: 36px; font-weight: 900; color: ${T.appText}; line-height: 1.05; }
      .hw-card.pri .hw-ch { color: ${T.candPriText}; }
      .hw-py { font-size: 17px; font-weight: 700; color: ${T.appText2}; margin-top: 2px; white-space: nowrap; }
      .hw-card.pri .hw-py { color: ${T.accentBg}; }
    `,
    bodyHtml: phoneShell(`
      <div class="hw-stage">
        <div class="chat-area">
          ${s.chat.map((b) => `<div class="bubble ${b.kind}">${esc(b.text)}</div>`).join("")}
        </div>
        <div class="hw-svg-wrap">
          <svg width="450" height="450" viewBox="0 0 320 320" fill="none" xmlns="http://www.w3.org/2000/svg">
            <rect x="28" y="28" width="264" height="264" rx="28" fill="#F2F8F6" stroke="#CFE3DD" stroke-width="2.5" stroke-dasharray="10 10"/>
            <line x1="160" y1="36" x2="160" y2="284" stroke="#DCECE7" stroke-width="2" stroke-dasharray="6 8"/>
            <line x1="36" y1="160" x2="284" y2="160" stroke="#DCECE7" stroke-width="2" stroke-dasharray="6 8"/>
            <text x="160" y="218" text-anchor="middle" font-family="'KaiTi', 'DFKai-SB', 'BiauKai', 'Noto Serif TC', 'MS Mincho', serif" font-size="206" font-weight="500" fill="none" stroke="#5EEAD4" stroke-width="14" stroke-linejoin="round" opacity="0.45">${esc(s.strokeChar)}</text>
            <text x="160" y="218" text-anchor="middle" font-family="'KaiTi', 'DFKai-SB', 'BiauKai', 'Noto Serif TC', 'MS Mincho', serif" font-size="206" font-weight="500" fill="#0F766E" stroke="#0F766E" stroke-width="2.2" stroke-linejoin="round">${esc(s.strokeChar)}</text>
          </svg>
        </div>
        <div class="input-bar">
          <div class="input-text"><span class="composing-u">${esc(s.strokeChar)}</span></div>
          <div class="send-btn">➤</div>
        </div>
      </div>
      <div class="ime-wrap">
        <div class="hw-cand-bar">
          ${s.candidates.map((c, idx) => `<div class="hw-card${idx === 0 ? " pri" : ""}"><div class="hw-ch">${esc(c.ch)}</div><div class="hw-py">${esc(c.py)}</div></div>`).join("")}
        </div>
        <div class="kb-body" style="padding:12px 10px 22px;">
          <div class="kb-row">
            <div class="k fn" style="flex:1.15;">${esc(s.kbBtn)}</div>
            <div class="k" style="flex:0.75;">，</div>
            <div class="k space" style="flex:2.1;">${esc(s.spaceBtn)}</div>
            <div class="k fn" style="flex:1.25;background:${T.candPriBg};color:${T.candPriText};border:1.8px solid #8FD1C5;font-size:21px;">${esc(s.restoreBtn)}</div>
            <div class="k fn" style="flex:0.85;">⌫</div>
            <div class="k accent" style="flex:1.15;">↵</div>
          </div>
        </div>
      </div>
    `, s.screenNote),
  });
}

const THEME_SWATCHES = [
  "background:#DDF3EF;border-color:#0F766E;color:#0F5E57;",
  "background:#0D1615;color:#ECF6F4;",
  "background:#F7F6F2;border-color:#E4E0D6;color:#1C1917;",
  "background:#F4F7F2;border-color:#D7E2D2;color:#1B2619;",
  "background:#FFF6F8;border-color:#F3DCE3;color:#3A1C26;",
  "background:#F5FAFC;border-color:#D9E8F0;color:#0C2233;",
  "background:#0B1320;color:#EDF2FA;",
  "background:#000000;color:#F8FAFC;",
];

function renderShot05(loc) {
  const s = loc.shot05;
  return screenPage(loc, {
    pill: s.pill,
    title: s.title,
    sub: s.sub,
    extraCss: `
      .set-wrap { padding: 14px 28px; flex: 1; display: flex; flex-direction: column; gap: 18px; }
      .set-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
      .set-brand { display: flex; align-items: center; gap: 14px; min-width: 0; }
      .set-brand-t { font-size: 30px; font-weight: 900; color: ${T.appText}; white-space: nowrap; }
      .set-brand-s { font-size: 19px; color: ${T.appText2}; font-weight: 600; }
      .armor-pill {
        padding: 8px 16px; border-radius: 999px;
        background: ${T.candPriBg}; color: ${T.candPriText};
        font-size: 19px; font-weight: 800; border: 1.5px solid #9AD3C8;
        white-space: nowrap; flex-shrink: 0;
      }
      .set-card {
        background: #FFFFFF;
        border: 2px solid ${T.appBorder};
        border-radius: 22px;
        padding: 18px 20px;
        box-shadow: 0 4px 14px rgba(18,32,30,0.04);
      }
      .set-ctitle { font-size: 24px; font-weight: 800; color: ${T.appText}; margin-bottom: 12px; }
      .theme-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; }
      .tchip {
        height: 60px; border-radius: 14px; padding: 0 6px;
        display: flex; align-items: center; justify-content: center;
        font-size: 20px; font-weight: 800;
        border: 2px solid transparent;
        text-align: center;
        line-height: 1.15;
      }
      html.locale-latin .tchip { font-size: 17px; }
      html.locale-th .tchip { font-size: 17px; }
      html.locale-ru .tchip { font-size: 16px; }
      html.locale-sea .tchip { font-size: 16px; }
      html.locale-sea .resize-box .k.sea4-key { height: 58px; font-size: 22px; }
      html.locale-sea .resize-box .kb-body { gap: 7px; }
      .resize-pill {
        position: absolute; top: -50px; left: 50%; transform: translateX(-50%);
        background: #FFFFFF; border: 2.5px solid #E11D48; color: #9F1239;
        padding: 6px 24px; border-radius: 999px;
        font-size: 22px; font-weight: 800;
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
        text-align: center; padding: 14px 0 18px; font-size: 21px;
        font-weight: 700; color: #9F1239;
      }
    `,
    bodyHtml: phoneShell(`
      <div class="set-wrap">
        <div class="set-head">
          <div class="set-brand">
            ${zenSealSvg(56)}
            <div>
              <div class="set-brand-t">${esc(s.brandTitle)}</div>
              <div class="set-brand-s">${esc(s.brandSub)}</div>
            </div>
          </div>
          <div class="armor-pill">${esc(s.armorPill)}</div>
        </div>
        <div class="set-card">
          <div class="set-ctitle">${esc(s.themesTitle)}</div>
          <div class="theme-grid">
            ${s.themes.map((name, i) => `<div class="tchip" style="${THEME_SWATCHES[i]}">${esc(name)}</div>`).join("")}
          </div>
        </div>
        <div class="set-card" style="display:flex;align-items:center;justify-content:space-between;gap:14px;">
          <div>
            <div style="font-size:24px;font-weight:800;color:${T.appText};">${esc(s.resizeTitle)}</div>
            <div style="font-size:19px;color:${T.appText2};margin-top:4px;">${esc(s.resizeSub)}</div>
          </div>
          <div style="background:${T.accentBg};color:#FFFFFF;padding:11px 22px;border-radius:14px;font-size:22px;font-weight:800;white-space:nowrap;flex-shrink:0;">${esc(s.doneBtn)}</div>
        </div>
      </div>
      <div class="ime-wrap" style="padding-top:14px;">
        <div class="resize-pill">${esc(s.resizePill)}</div>
        <div class="resize-box">
          <div class="handle-top">≡</div>
          <div class="handle-bot">≡</div>
          <div class="handle-l">‖</div>
          <div class="handle-r">‖</div>
          <div class="handle-c">✥</div>
          <div class="kb-body" style="padding:10px 8px;">${renderKeyboard(loc.keyboardKind, {
            toggleLabel: loc.toggleLabel,
            toggleBadge: loc.toggleBadge,
            spaceLabel: loc.spaceLabel,
          })}</div>
        </div>
        <div class="bot-note">${esc(s.botNote)}</div>
      </div>
    `),
  });
}

function renderShot06(loc) {
  const s = loc.shot06;
  return screenPage(loc, {
    pill: s.pill,
    title: s.title,
    sub: s.sub,
    extraCss: `
      .sec-wrap { padding: 14px 30px 26px; flex: 1; display: flex; flex-direction: column; gap: 20px; }
      .sec-head { display: flex; align-items: center; gap: 16px; margin-bottom: 4px; }
      .sec-t { font-size: 34px; font-weight: 900; color: ${T.appText}; }
      .sec-s { font-size: 21px; color: ${T.accentBg}; font-weight: 700; margin-top: 2px; }
      .sec-card {
        background: #FFFFFF;
        border: 2px solid ${T.appBorder};
        border-radius: 24px;
        padding: 25px 28px;
        box-shadow: 0 4px 16px rgba(18,32,30,0.04);
      }
      .sec-card.hi {
        background: ${T.candPriBg};
        border: 2.5px solid ${T.accentBg};
      }
      .sec-ct {
        font-size: 26px; font-weight: 900; color: ${T.appText};
        margin-bottom: 10px; display: flex; align-items: center; gap: 10px;
      }
      html.locale-latin .sec-ct { font-size: 23px; }
      html.locale-th .sec-ct { font-size: 23px; }
      html.locale-sea .sec-ct { font-size: 21px; line-height: 1.38; }
      .sec-card.hi .sec-ct { color: ${T.candPriText}; }
      .sec-p { font-size: 23px; color: ${T.appText2}; line-height: 1.54; font-weight: 500; }
      html.locale-latin .sec-p { font-size: 20px; line-height: 1.48; }
      html.locale-th .sec-p { font-size: 20px; line-height: 1.54; }
      html.locale-sea .sec-p { font-size: 19px; line-height: 1.58; }
      .sec-card.hi .sec-p { color: #0F4D47; }
      .sec-stats {
        margin-top: auto;
        display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px;
      }
      .stat-tile {
        background: #FFFFFF;
        border: 2px solid #D0E3DC;
        border-radius: 20px;
        padding: 24px 12px;
        text-align: center;
        box-shadow: 0 4px 14px rgba(18,32,30,0.04);
      }
      .stat-v { font-size: 35px; font-weight: 900; color: ${T.accentBg}; }
      .stat-l { font-size: 19px; font-weight: 700; color: ${T.appText2}; margin-top: 6px; }
      html.locale-latin .stat-l { font-size: 17px; }
      html.locale-ru .stat-l { font-size: 16px; }
      html.locale-sea .stat-l { font-size: 16px; }
    `,
    bodyHtml: phoneShell(`
      <div class="sec-wrap">
        <div class="sec-head">
          ${zenSealSvg(64)}
          <div>
            <div class="sec-t">${esc(s.headTitle)}</div>
            <div class="sec-s">${esc(s.headSub)}</div>
          </div>
        </div>
        <div class="sec-card hi">
          <div class="sec-ct">
            <svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="#0F766E" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="m9 12 2 2 4-4"/></svg>
            <span>${esc(s.card1Title)}</span>
          </div>
          <div class="sec-p">${s.card1Lines.map(esc).join("<br/>")}</div>
        </div>
        <div class="sec-card">
          <div class="sec-ct">
            <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#0F766E" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;"><rect x="3" y="11" width="18" height="11" rx="2" ry="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg>
            <span>${esc(s.card2Title)}</span>
          </div>
          <div class="sec-p">${s.card2Lines.map(esc).join("<br/>")}</div>
        </div>
        <div class="sec-card">
          <div class="sec-ct">
            <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="#0F766E" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;"><path d="M12 2 4 6v6c0 5.5 3.4 10.6 8 12 4.6-1.4 8-6.5 8-12V6l-8-4z"/><circle cx="12" cy="11" r="2.2"/><path d="M12 13.2V16"/></svg>
            <span>${esc(s.card3Title)}</span>
          </div>
          <div class="sec-p">${s.card3Lines.map(esc).join("<br/>")}</div>
        </div>
        <div class="sec-card" style="display:flex;align-items:center;justify-content:space-between;gap:12px;">
          <div>
            <div style="font-size:25px;font-weight:800;color:${T.appText};">${esc(s.card4Title)}</div>
            <div style="font-size:20px;color:${T.appText2};margin-top:4px;">${esc(s.card4Sub)}</div>
          </div>
          <div style="font-size:23px;font-weight:900;color:${T.accentBg};white-space:nowrap;">${esc(s.card4Badge)}</div>
        </div>
        <div class="sec-stats">
          ${s.stats.map((st) => `<div class="stat-tile"><div class="stat-v">${esc(st.v)}</div><div class="stat-l">${esc(st.l)}</div></div>`).join("")}
        </div>
      </div>
    `),
  });
}

function renderShot07(loc) {
  const s = loc.shot07;
  return screenPage(loc, {
    pill: s.pill,
    title: s.title,
    sub: s.sub,
    extraCss: `
      .tx-bar {
        margin: 10px 12px 6px;
        padding: 14px 18px;
        border-radius: 18px;
        background: ${T.candPriBg};
        border: 2px solid #8CD0C4;
        display: flex; align-items: center; justify-content: space-between;
        gap: 12px;
      }
      .tx-label { font-size: 19px; font-weight: 800; color: ${T.accentBg}; }
      .tx-out { font-size: 26px; font-weight: 800; color: ${T.appText}; margin-top: 2px; }
      .tx-btn {
        background: ${T.accentBg}; color: #FFFFFF;
        padding: 12px 20px; border-radius: 14px;
        font-size: 22px; font-weight: 800;
        white-space: nowrap; flex-shrink: 0;
      }
      .glide-svg {
        position: absolute; inset: 0; pointer-events: none;
      }
    `,
    bodyHtml: phoneShell(`
      <div class="chat-area">
        ${s.chat.map((b) => `<div class="bubble ${b.kind}">${esc(b.text)}</div>`).join("")}
      </div>
      <div class="input-bar">
        <div class="input-text"><span class="composing-u">${esc(s.inputComposing)}</span></div>
        <div class="send-btn">➤</div>
      </div>
      <div class="ime-wrap">
        ${imeToolbar(loc, "tx")}
        <div class="tx-bar">
          <div>
            <div class="tx-label">${esc(s.txLabel)}</div>
            <div class="tx-out">${esc(s.txOut)}</div>
          </div>
          <div class="tx-btn">${esc(s.txBtn)}</div>
        </div>
        <div class="kb-body" style="position:relative;">
          ${renderKeyboard(s.glideKind, {
            toggleLabel: s.glideToggle,
            spaceLabel: s.glideSpace,
          })}
          <svg class="glide-svg" viewBox="0 0 834 400" fill="none" xmlns="http://www.w3.org/2000/svg">
            <path d="M376 58 L295 58 C200 72, 128 118, 96 154 C190 144, 480 100, 624 58 C606 122, 586 196, 566 250" stroke="#5EEAD4" stroke-width="20" stroke-linecap="round" stroke-linejoin="round" opacity="0.52"/>
            <path d="M376 58 L295 58 C200 72, 128 118, 96 154 C190 144, 480 100, 624 58 C606 122, 586 196, 566 250" stroke="#0F766E" stroke-width="9" stroke-linecap="round" stroke-linejoin="round"/>
            <circle cx="376" cy="58" r="10" fill="#0F766E" opacity="0.88"/>
            <circle cx="566" cy="250" r="8" fill="#0F766E"/>
          </svg>
        </div>
      </div>
    `, s.screenNote),
  });
}

function buildJobsForLocale(loc) {
  const isCustom = Boolean(loc.isCustom);
  const outDir = path.join(isCustom ? CUSTOM_STORE_DIR : I18N_STORE_DIR, loc.slug);
  fs.mkdirSync(outDir, { recursive: true });
  return [
    { slug: loc.slug, isCustom, name: "play-feature-graphic-1024x500.png", out: path.join(outDir, "play-feature-graphic-1024x500.png"), w: 1024, h: 500, html: renderFeatureGraphic(loc), isFeature: true },
    { slug: loc.slug, isCustom, name: "01-zhuyin-shorthand.png", out: path.join(outDir, "01-zhuyin-shorthand.png"), w: 1080, h: 1920, html: renderShot01(loc) },
    { slug: loc.slug, isCustom, name: "02-eight-way-flick.png", out: path.join(outDir, "02-eight-way-flick.png"), w: 1080, h: 1920, html: renderShot02(loc) },
    { slug: loc.slug, isCustom, name: "03-offline-voice.png", out: path.join(outDir, "03-offline-voice.png"), w: 1080, h: 1920, html: renderShot03(loc) },
    { slug: loc.slug, isCustom, name: "04-fullscreen-handwriting.png", out: path.join(outDir, "04-fullscreen-handwriting.png"), w: 1080, h: 1920, html: renderShot04(loc) },
    { slug: loc.slug, isCustom, name: "05-themes-and-resize.png", out: path.join(outDir, "05-themes-and-resize.png"), w: 1080, h: 1920, html: renderShot05(loc) },
    { slug: loc.slug, isCustom, name: "06-privacy-armor.png", out: path.join(outDir, "06-privacy-armor.png"), w: 1080, h: 1920, html: renderShot06(loc) },
    { slug: loc.slug, isCustom, name: "07-offline-translate-glide.png", out: path.join(outDir, "07-offline-translate-glide.png"), w: 1080, h: 1920, html: renderShot07(loc) },
  ];
}

async function run() {
  fs.mkdirSync(SHOTS_DIR, { recursive: true });
  fs.mkdirSync(I18N_STORE_DIR, { recursive: true });
  fs.mkdirSync(CUSTOM_STORE_DIR, { recursive: true });
  fs.mkdirSync(WEB_SHOTS_DIR, { recursive: true });

  const jobs = TARGET_LOCALES.flatMap(buildJobsForLocale);
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "kw-store-assets-"));
  const CONCURRENCY = 4;
  let nextIdx = 0;

  async function worker() {
    while (nextIdx < jobs.length) {
      const idx = nextIdx++;
      const job = jobs[idx];
      const htmlPath = path.join(tmpDir, `${job.slug}-${job.name}.html`);
      fs.writeFileSync(htmlPath, job.html, "utf8");
      const fileUrl = `file:///${htmlPath.replace(/\\/g, "/")}`;
      await execFileAsync(BROWSER, [
        "--headless=new",
        "--disable-gpu",
        "--no-sandbox",
        "--hide-scrollbars",
        "--force-device-scale-factor=1",
        `--window-size=${job.w},${job.h}`,
        `--screenshot=${job.out}`,
        fileUrl,
      ]);

      if (job.isCustom) {
        // Custom store listings stay strictly under store-assets/custom/<slug>/
      } else if (job.slug === "zh-tw") {
        if (job.isFeature) {
          fs.copyFileSync(job.out, path.join(STORE_DIR, job.name));
        } else {
          fs.copyFileSync(job.out, path.join(SHOTS_DIR, job.name));
          fs.copyFileSync(job.out, path.join(WEB_SHOTS_DIR, job.name));
        }
      } else if (!job.isFeature) {
        const webLocaleDir = path.join(WEB_SHOTS_DIR, job.slug);
        fs.mkdirSync(webLocaleDir, { recursive: true });
        fs.copyFileSync(job.out, path.join(webLocaleDir, job.name));
      }

      const sz = fs.statSync(job.out).size;
      console.log(`[OK] ${job.slug}/${job.name} (${job.w}x${job.h}, ${sz} B)`);
    }
  }

  try {
    await Promise.all(Array.from({ length: Math.min(CONCURRENCY, jobs.length) }, () => worker()));
    console.log(`\nDone: rendered ${jobs.length} PNG assets across ${TARGET_LOCALES.length} locale(s).`);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
}

run().catch((err) => {
  console.error(err);
  process.exit(1);
});
