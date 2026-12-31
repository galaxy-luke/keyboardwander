/**
 * Keyboard-Wander (鍵盤漫遊) Unified Zero-PII Operations Worker (Cloudflare Workers + D1 + R2 + Static Assets)
 * Domain: keyboardwander.kiliancraft.com / keyboardwander-admin.kiliancraft.com (under kiliancraft.com; www.kiliancraft.com stays untouched)
 *
 * Privacy Constitution:
 *  - NEVER stores client IP addresses, User-Agent strings, cookies, or device IDs in D1/R2.
 *  - Download analytics increment ONLY (pack_id, version, day_utc) counters.
 *  - Contact form stores ONLY user-submitted message fields with honeypot + in-memory rate throttle.
 *  - Debug ticket endpoint enforces strict numeric schema & strips any unknown fields.
 *  - Admin endpoints enforce constant-time SHA-256 Bearer token comparison.
 */

import { blake3Hex512 } from "./blake3.js";

const JSON_HEADERS = {
  "content-type": "application/json; charset=utf-8",
  "cache-control": "no-store",
  "x-content-type-options": "nosniff",
  "x-frame-options": "DENY",
  "referrer-policy": "no-referrer",
};

const WEBSITE_CSP =
  "default-src 'self'; script-src 'self' https://challenges.cloudflare.com; style-src 'self' 'unsafe-inline'; img-src 'self' blob:; font-src 'self'; connect-src 'self'; frame-src 'self' https://challenges.cloudflare.com; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

function withSiteSecurityHeaders(assetRes) {
  const headers = new Headers(assetRes.headers);
  if (headers.get("content-type") === "text/plain") {
    headers.set("content-type", "text/plain; charset=utf-8");
  }
  headers.set("content-security-policy", WEBSITE_CSP);
  headers.set("strict-transport-security", "max-age=31536000; includeSubDomains");
  headers.set("permissions-policy", "camera=(), microphone=(), geolocation=(), payment=(), usb=()");
  headers.set("referrer-policy", "no-referrer");
  headers.set("x-content-type-options", "nosniff");
  headers.set("x-frame-options", "DENY");
  const body = assetRes.status === 204 || assetRes.status === 304 ? null : assetRes.body;
  return new Response(body, {
    status: assetRes.status,
    statusText: assetRes.statusText,
    headers,
  });
}

const WEB_LOCALE_BCP47 = Object.freeze({
  "zh-tw": "zh-Hant",
  "zh-cn": "zh-Hans",
  en: "en",
  ja: "ja",
  ko: "ko",
  vi: "vi",
  th: "th",
  id: "id",
  ms: "ms",
  fil: "fil",
  my: "my",
  km: "km",
  lo: "lo",
  es: "es",
  fr: "fr",
  de: "de",
  pt: "pt",
  it: "it",
  ru: "ru",
});

const WEB_LOCALE_OG = Object.freeze({
  "zh-tw": "zh_TW",
  "zh-cn": "zh_CN",
  en: "en_US",
  ja: "ja_JP",
  ko: "ko_KR",
  vi: "vi_VN",
  th: "th_TH",
  id: "id_ID",
  ms: "ms_MY",
  fil: "tl_PH",
  my: "my_MM",
  km: "km_KH",
  lo: "lo_LA",
  es: "es_ES",
  fr: "fr_FR",
  de: "de_DE",
  pt: "pt_PT",
  it: "it_IT",
  ru: "ru_RU",
});

const WEB_SHOT_LOCALES = new Set(["zh-tw", "zh-cn", "en", "ja", "ko", "vi", "th", "id", "ms", "fil", "my", "km", "lo", "es", "fr", "de", "pt", "it", "ru"]);
const webSeoDictCache = new Map();

function escapeHtmlText(str) {
  return String(str).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
}

function escapeHtmlAttr(str) {
  return escapeHtmlText(str).replace(/"/g, "&quot;");
}

async function loadWebSeoMeta(env, origin, slug, pageKey) {
  let dict = webSeoDictCache.get(slug);
  if (!dict) {
    try {
      const res = await env.ASSETS.fetch(new Request(new URL(`/i18n/${slug}.json`, origin)));
      if (!res.ok) return null;
      const ct = (res.headers.get("content-type") || "").toLowerCase();
      if (!ct.includes("json")) return null;
      const parsed = await res.json();
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
      dict = {
        "index.meta.title": parsed["index.meta.title"],
        "index.meta.description": parsed["index.meta.description"],
        "privacy.meta.title": parsed["privacy.meta.title"],
        "privacy.meta.description": parsed["privacy.meta.description"],
        "terms.meta.title": parsed["terms.meta.title"],
        "terms.meta.description": parsed["terms.meta.description"],
      };
      webSeoDictCache.set(slug, dict);
    } catch {
      return null;
    }
  }
  const title = dict[`${pageKey}.meta.title`];
  const description = dict[`${pageKey}.meta.description`];
  if (typeof title !== "string" && typeof description !== "string") return null;
  return { title, description };
}

async function withLocalizedSeoResponse(assetRes, env, origin, slug, bcp47, pageKey, canonicalUrl) {
  const baseRes = withLocaleHeaders(assetRes, bcp47);
  const ct = (baseRes.headers.get("content-type") || "").toLowerCase();
  if (baseRes.status !== 200 || !ct.includes("text/html")) {
    return baseRes;
  }
  const meta = await loadWebSeoMeta(env, origin, slug, pageKey);
  let html = await baseRes.text();
  html = html.replace(/<html\s+lang="[^"]*"/i, `<html lang="${escapeHtmlAttr(bcp47)}"`);
  html = html.replace(
    /<link\s+rel="canonical"\s+href="[^"]*"\s*\/?>/i,
    `<link rel="canonical" href="${escapeHtmlAttr(canonicalUrl)}" />`,
  );
  const ogLocale = WEB_LOCALE_OG[slug] || bcp47.replace("-", "_");
  html = html.replace(
    /<meta\s+property="og:locale"\s+content="[^"]*"\s*\/?>/i,
    `<meta property="og:locale" content="${escapeHtmlAttr(ogLocale)}" />`,
  );
  html = html.replace(
    /<meta\s+property="og:url"\s+content="[^"]*"\s*\/?>/i,
    `<meta property="og:url" content="${escapeHtmlAttr(canonicalUrl)}" />`,
  );
  const shotSlug = WEB_SHOT_LOCALES.has(slug) ? slug : "en";
  const ogImageUrl = shotSlug === "zh-tw"
    ? `${origin}/screenshots/01-zhuyin-shorthand.png`
    : `${origin}/screenshots/${shotSlug}/01-zhuyin-shorthand.png`;
  html = html.replace(
    /<meta\s+property="og:image"\s+content="[^"]*"\s*\/?>/i,
    `<meta property="og:image" content="${escapeHtmlAttr(ogImageUrl)}" />`,
  );
  html = html.replace(
    /<meta\s+name="twitter:image"\s+content="[^"]*"\s*\/?>/i,
    `<meta name="twitter:image" content="${escapeHtmlAttr(ogImageUrl)}" />`,
  );
  if (meta && typeof meta.title === "string") {
    const safeTitleText = escapeHtmlText(meta.title);
    const safeTitleAttr = escapeHtmlAttr(meta.title);
    html = html.replace(
      /(<title\b[^>]*>)[\s\S]*?(<\/title>)/i,
      () => `<title data-i18n="${pageKey}.meta.title">${safeTitleText}</title>`,
    );
    html = html.replace(
      /<meta\s+property="og:title"\s+content="[^"]*"\s*\/?>/i,
      () => `<meta property="og:title" content="${safeTitleAttr}" />`,
    );
    html = html.replace(
      /<meta\s+name="twitter:title"\s+content="[^"]*"\s*\/?>/i,
      () => `<meta name="twitter:title" content="${safeTitleAttr}" />`,
    );
  }
  if (meta && typeof meta.description === "string") {
    const safeDescAttr = escapeHtmlAttr(meta.description);
    html = html.replace(
      /<meta\s+name="description"[^>]*\/?>/i,
      () => `<meta name="description" data-i18n-attr="content:${pageKey}.meta.description" content="${safeDescAttr}" />`,
    );
    html = html.replace(
      /<meta\s+property="og:description"\s+content="[^"]*"\s*\/?>/i,
      () => `<meta property="og:description" content="${safeDescAttr}" />`,
    );
    html = html.replace(
      /<meta\s+name="twitter:description"\s+content="[^"]*"\s*\/?>/i,
      () => `<meta name="twitter:description" content="${safeDescAttr}" />`,
    );
  }
  const headers = new Headers(baseRes.headers);
  headers.delete("content-length");
  headers.delete("content-encoding");
  return new Response(html, {
    status: baseRes.status,
    statusText: baseRes.statusText,
    headers,
  });
}

function withLocaleHeaders(assetRes, bcp47) {
  const res = withSiteSecurityHeaders(assetRes);
  if (bcp47) {
    res.headers.set("content-language", bcp47);
  }
  return res;
}

function adminCorsHeaders(request, env) {
  const origin = request.headers.get("origin") || "";
  const allowed = new Set([
    env.ADMIN_DOMAIN ? `https://${env.ADMIN_DOMAIN}` : "",
    "https://keyboardwander-admin.pages.dev",
  ]);
  const headers = { ...JSON_HEADERS, vary: "Origin" };
  if (origin && allowed.has(origin)) {
    headers["access-control-allow-origin"] = origin;
    headers["access-control-allow-methods"] = "GET, POST, PUT, PATCH, DELETE, OPTIONS";
    headers["access-control-allow-headers"] = "authorization, content-type";
    headers["access-control-max-age"] = "86400";
  }
  return headers;
}

const ALLOWED_CONTACT_CATEGORIES = new Set(["bug", "feature", "security", "sponsor", "other"]);
const ALLOWED_CONTACT_STATUSES = new Set([
  "new",
  "in_progress",
  "waiting_user",
  "replied",
  "resolved",
  "archived",
]);
const ALLOWED_TICKET_STATUSES = new Set(["open", "resolved"]);
const ALLOWED_WEB_SECTIONS = new Set([
  "page_home",
  "screenshots",
  "features",
  "security",
  "offline-ai",
  "inputs",
  "guide",
  "capsule-zones",
  "dict-guide",
  "support",
  "contact",
]);
const ALLOWED_WEB_EVENT_KEYS = new Set([
  "theme_light",
  "theme_dark",
  "crypto_tab_evm",
  "crypto_tab_tron",
  "crypto_tab_sol",
  "crypto_copy",
  "kofi_click",
  "github_click",
  "swipe_card_nav",
  "contact_bug",
  "contact_feature",
  "contact_security",
  "contact_sponsor",
  "contact_other",
]);
const SHOT_OPEN_EVENT_RE = /^shot_open_(?:[1-9]|1[0-9]|20)$/;
function isAllowedWebEventKey(key) {
  return ALLOWED_WEB_EVENT_KEYS.has(key) || SHOT_OPEN_EVENT_RE.test(key);
}
const ALLOWED_PIXEL_PACK_LICENSES = new Set([
  "MIT",
  "CC0-1.0",
  "Apache-2.0",
  "BSD-2-Clause",
  "BSD-3-Clause",
  "ISC",
  "Unlicense",
  "CC-BY-4.0",
  "CC-BY-3.0",
]);
const webMetricThrottle = new Map();
const consumedWishPows = new Map();
let ephemeralPowSecretHex = null;

async function checkWebMetricRateLimit(request, maxPer10Min = 60) {
  const cfIp = request.headers.get("cf-connecting-ip") || "anon";
  const now = Date.now();
  const windowMs = 10 * 60 * 1000;
  const bucket = Math.floor(now / windowMs);
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(`wm:${bucket}:${cfIp}`));
  const key = Array.from(new Uint8Array(digest).slice(0, 8)).map((x) => x.toString(16).padStart(2, "0")).join("");
  if (webMetricThrottle.size > 4000) webMetricThrottle.clear();
  const rec = webMetricThrottle.get(key) || { count: 0, exp: now + windowMs };
  if (now > rec.exp) { rec.count = 0; rec.exp = now + windowMs; }
  rec.count += 1;
  webMetricThrottle.set(key, rec);
  return rec.count <= maxPer10Min;
}
const MAX_ATTACHMENTS = 8;
const MAX_ATTACHMENT_BYTES = 4 * 1024 * 1024;
const MAX_TOTAL_ATTACHMENT_BYTES = 24 * 1024 * 1024;

function detectImageType(bytes) {
  if (!bytes || bytes.length < 12) return null;
  // PNG: 89 50 4E 47 0D 0A 1A 0A
  if (
    bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47 &&
    bytes[4] === 0x0d && bytes[5] === 0x0a && bytes[6] === 0x1a && bytes[7] === 0x0a
  ) {
    return { mime: "image/png", ext: "png" };
  }
  // JPEG: FF D8 FF
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) {
    return { mime: "image/jpeg", ext: "jpg" };
  }
  // WebP: RIFF....WEBP
  if (
    bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46 &&
    bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50
  ) {
    return { mime: "image/webp", ext: "webp" };
  }
  return null;
}

const CATEGORY_LABEL_ZH = {
  bug: "問題回報 / Bug",
  feature: "功能建議",
  security: "隱私安全",
  sponsor: "贊助合作",
  other: "其他詢問",
};

async function sendTelegramText(env, text) {
  const token = env.TELEGRAM_BOT_TOKEN;
  const chatId = env.TELEGRAM_CHAT_ID;
  if (!token || !chatId) return { sent: false, reason: "not_configured" };
  const res = await fetch(`https://api.telegram.org/bot${token}/sendMessage`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      chat_id: chatId,
      text: String(text).slice(0, 3900),
      disable_web_page_preview: true,
    }),
  });
  if (!res.ok) {
    const errText = await res.text().catch(() => "");
    return { sent: false, reason: `telegram_${res.status}: ${errText.slice(0, 120)}` };
  }
  return { sent: true };
}

async function notifyNewContactTelegram(env, info, uploadedImages) {
  if (!env.TELEGRAM_BOT_TOKEN || !env.TELEGRAM_CHAT_ID) return;
  const cat = CATEGORY_LABEL_ZH[info.category] || info.category;
  const adminUrl = env.ADMIN_DOMAIN ? `https://${env.ADMIN_DOMAIN}` : "https://keyboardwander-admin.kiliancraft.com";
  const lines = [
    `[鍵盤漫遊] 新回報 #${info.id || "-"}`,
    `分類：${cat}`,
    `稱呼：${info.senderName || "未填"}`,
    `信箱：${info.replyEmail || "未填"}`,
    `附件：${uploadedImages.length} 張`,
    `---`,
    info.message.length > 700 ? info.message.slice(0, 700) + "…" : info.message,
    `---`,
    `處理後台：${adminUrl}`,
  ];
  await sendTelegramText(env, lines.join("\n")).catch(() => {});

  // Forward attached screenshots directly to Telegram chat (keeps R2 objects private)
  const token = env.TELEGRAM_BOT_TOKEN;
  const chatId = env.TELEGRAM_CHAT_ID;
  for (let i = 0; i < uploadedImages.length; i++) {
    const img = uploadedImages[i];
    const fd = new FormData();
    fd.append("chat_id", chatId);
    fd.append("caption", `單號 #${info.id || "-"} 附件 ${i + 1}/${uploadedImages.length}`);
    fd.append("photo", new Blob([img.bytes], { type: img.mime }), `shot-${i + 1}.${img.ext}`);
    await fetch(`https://api.telegram.org/bot${token}/sendPhoto`, {
      method: "POST",
      body: fd,
    }).catch(() => {});
  }
}

// Volatile per-isolate burst throttle (keyed by ephemeral SHA-256 bucket, never persisted)
const contactThrottle = new Map();

function todayUtc() {
  return new Date().toISOString().slice(0, 10);
}

async function isAdminAuthorized(request, env) {
  const token = env.ADMIN_API_TOKEN;
  if (!token) return false;
  const auth = request.headers.get("authorization") || "";
  const expected = `Bearer ${token}`;
  const enc = new TextEncoder();
  const [hAuth, hExp] = await Promise.all([
    crypto.subtle.digest("SHA-256", enc.encode(auth)),
    crypto.subtle.digest("SHA-256", enc.encode(expected)),
  ]);
  const a = new Uint8Array(hAuth);
  const b = new Uint8Array(hExp);
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

async function checkEphemeralRateLimit(request, maxPer10Min = 5) {
  const cfIp = request.headers.get("cf-connecting-ip") || "anon";
  const now = Date.now();
  const windowMs = 10 * 60 * 1000;
  // Hash with per-10-min salt so even RAM never keeps plain IP
  const bucket = Math.floor(now / windowMs);
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(`${bucket}:${cfIp}`));
  const key = Array.from(new Uint8Array(digest).slice(0, 8)).map((x) => x.toString(16).padStart(2, "0")).join("");

  if (contactThrottle.size > 2000) contactThrottle.clear();
  const rec = contactThrottle.get(key) || { count: 0, exp: now + windowMs };
  if (now > rec.exp) {
    rec.count = 0;
    rec.exp = now + windowMs;
  }
  rec.count += 1;
  contactThrottle.set(key, rec);
  return rec.count <= maxPer10Min;
}

async function sha256Hex(str) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(str));
  return Array.from(new Uint8Array(buf))
    .map((x) => x.toString(16).padStart(2, "0"))
    .join("");
}

function getPowSecretSource(env) {
  if (env.POW_HMAC_SECRET && String(env.POW_HMAC_SECRET).trim().length >= 16) {
    return `pow-dedicated:${String(env.POW_HMAC_SECRET).trim()}`;
  }
  if (env.ADMIN_API_TOKEN && String(env.ADMIN_API_TOKEN).trim().length >= 16) {
    return `pow-derived-v2:${String(env.ADMIN_API_TOKEN).trim()}`;
  }
  if (!ephemeralPowSecretHex) {
    const rnd = new Uint8Array(32);
    crypto.getRandomValues(rnd);
    ephemeralPowSecretHex = Array.from(rnd).map((x) => x.toString(16).padStart(2, "0")).join("");
  }
  return `pow-ephemeral:${ephemeralPowSecretHex}`;
}

async function signWishChallenge(env, ts, salt, challenge, maxNum) {
  const enc = new TextEncoder();
  const keyMaterial = await crypto.subtle.digest("SHA-256", enc.encode(getPowSecretSource(env)));
  const key = await crypto.subtle.importKey(
    "raw",
    keyMaterial,
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sigBuf = await crypto.subtle.sign("HMAC", key, enc.encode(`${ts}:${salt}:${challenge}:${maxNum}`));
  return Array.from(new Uint8Array(sigBuf).slice(0, 12))
    .map((x) => x.toString(16).padStart(2, "0"))
    .join("");
}

// Single-use ALTCHA-style SHA-256 Proof-of-Work: zero third-party scripts, zero user typing!
async function createWishChallenge(env) {
  const rnd = new Uint8Array(10);
  crypto.getRandomValues(rnd);
  const salt = Array.from(rnd.slice(0, 8)).map((x) => x.toString(16).padStart(2, "0")).join("");
  const maxNum = 4000;
  const secretNum = 400 + (((rnd[8] << 8) | rnd[9]) % (maxNum - 400));
  const challenge = await sha256Hex(`${salt}:${secretNum}`);
  const ts = Math.floor(Date.now() / 1000);
  const sig = await signWishChallenge(env, ts, salt, challenge, maxNum);
  return { salt, challenge, max: maxNum, token: `${ts}.${salt}.${challenge}.${maxNum}.${sig}` };
}

async function consumeWishPowOnce(challenge) {
  const now = Date.now();
  if (consumedWishPows.size > 4000) {
    for (const [k, exp] of consumedWishPows.entries()) {
      if (now >= exp) consumedWishPows.delete(k);
    }
    if (consumedWishPows.size > 4000) consumedWishPows.clear();
  }
  const existingExp = consumedWishPows.get(challenge);
  if (existingExp && now < existingExp) return false;

  const cache = typeof caches !== "undefined" && caches?.default ? caches.default : null;
  const cacheReq = cache ? new Request(`https://pow-nonce.keyboardwander.internal/${challenge}`) : null;
  if (cache && cacheReq) {
    try {
      const hit = await cache.match(cacheReq);
      if (hit) {
        consumedWishPows.set(challenge, now + 660_000);
        return false;
      }
      await cache.put(
        cacheReq,
        new Response("1", { headers: { "cache-control": "public, max-age=660" } }),
      );
    } catch {
      // Fall back to isolate-local ledger if Cache API is unavailable in tests/dev
    }
  }
  consumedWishPows.set(challenge, now + 660_000);
  return true;
}

async function verifyWishChallenge(env, token, powNumber) {
  const parts = String(token || "").split(".");
  if (parts.length !== 5) return false;
  const ts = Number(parts[0]);
  const salt = parts[1];
  const challenge = parts[2];
  const maxNum = Number(parts[3]);
  const sig = parts[4];
  const n = Number(powNumber);
  if (!Number.isInteger(ts) || !Number.isInteger(maxNum) || !Number.isInteger(n)) return false;
  if (!/^[0-9a-f]{16}$/.test(salt) || !/^[0-9a-f]{64}$/.test(challenge)) return false;
  if (maxNum < 100 || maxNum > 20000 || n < 0 || n > maxNum) return false;
  const nowSec = Math.floor(Date.now() / 1000);
  if (nowSec - ts > 600 || ts - nowSec > 60) return false;
  const expectedSig = await signWishChallenge(env, ts, salt, challenge, maxNum);
  if (sig.length !== expectedSig.length) return false;
  let diff = 0;
  for (let i = 0; i < sig.length; i++) diff |= sig.charCodeAt(i) ^ expectedSig.charCodeAt(i);
  if (diff !== 0) return false;
  const digest = await sha256Hex(`${salt}:${n}`);
  if (digest !== challenge) return false;
  return consumeWishPowOnce(challenge);
}

async function verifyTurnstileToken(env, token) {
  const secret = env.TURNSTILE_SECRET_KEY;
  if (!secret) return false;
  const tok = String(token || "").trim();
  if (!tok || tok.length > 4096) return false;
  const fd = new URLSearchParams();
  fd.set("secret", secret);
  fd.set("response", tok);
  // Deliberately omit remoteip to keep Zero-PII invariant
  const res = await fetch("https://challenges.cloudflare.com/turnstile/v0/siteverify", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: fd.toString(),
  }).catch(() => null);
  if (!res || !res.ok) return false;
  const json = await res.json().catch(() => null);
  return Boolean(json && json.success === true);
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const path = url.pathname;

    // 1. Public signed manifest (cached at edge for 5 minutes)
    if (request.method === "GET" && path === "/manifest.json") {
      const obj = env.PACKS_BUCKET ? await env.PACKS_BUCKET.get("manifest.json") : null;
      if (!obj) {
        return new Response(JSON.stringify({ error: "manifest_not_published" }), {
          status: 404,
          headers: JSON_HEADERS,
        });
      }
      return new Response(obj.body, {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "public, max-age=300",
          "x-content-type-options": "nosniff",
        },
      });
    }

    // 2. Public R2 mirror download with anonymous daily +1 counter (0 IP / 0 UA)
    if (request.method === "GET" && path.startsWith("/packs/")) {
      const key = path.slice("/packs/".length);
      if (!key || key.includes("..") || key.startsWith("/")) {
        return new Response("Invalid key", { status: 400 });
      }
      const obj = env.PACKS_BUCKET ? await env.PACKS_BUCKET.get(`packs/${key}`) : null;
      if (!obj) return new Response("Not found", { status: 404 });

      if (env.DB) {
        const parts = key.split("/");
        let version = parts.length >= 2 ? parts[0].slice(0, 32) : "latest";
        let packId = (parts[parts.length - 1] || "unknown").slice(0, 96);
        const pxMatch = key.match(/^pixel\/([a-z0-9][a-z0-9-]{1,47})-v([0-9]+\.[0-9]+\.[0-9]+)\.kwpixel\.json$/);
        if (pxMatch) {
          packId = pxMatch[1].slice(0, 96);
          version = pxMatch[2].slice(0, 32);
        }
        await env.DB.prepare(
          `INSERT INTO pack_downloads_daily(pack_id, version, day_utc, download_count)
           VALUES (?1, ?2, ?3, 1)
           ON CONFLICT(pack_id, version, day_utc)
           DO UPDATE SET download_count = download_count + 1`
        ).bind(packId, version, todayUtc()).run();
      }
      return new Response(obj.body, {
        status: 200,
        headers: {
          "content-type": "application/octet-stream",
          "cache-control": "public, max-age=86400, immutable",
          "x-content-type-options": "nosniff",
        },
      });
    }

    // 3. Public Contact Us Form (POST /api/contact -> JSON or multipart/form-data w/ up to 4 images -> D1 + private R2 + Telegram push)
    if (request.method === "POST" && path === "/api/contact") {
      const allowed = await checkEphemeralRateLimit(request, 6);
      if (!allowed) {
        return new Response(JSON.stringify({ ok: false, error: "送出過於頻繁，請稍後再試" }), {
          status: 429,
          headers: JSON_HEADERS,
        });
      }
      const ctype = (request.headers.get("content-type") || "").toLowerCase();
      let data = {};
      const pendingImages = [];

      if (ctype.includes("multipart/form-data")) {
        let form;
        try {
          form = await request.formData();
        } catch {
          return new Response(JSON.stringify({ ok: false, error: "表單資料格式錯誤" }), {
            status: 400,
            headers: JSON_HEADERS,
          });
        }
        data = {
          sender_name: form.get("sender_name"),
          reply_email: form.get("reply_email"),
          category: form.get("category"),
          message: form.get("message"),
          website_hp: form.get("website_hp"),
        };
        const files = form.getAll("attachments").filter((v) => v && typeof v === "object" && typeof v.arrayBuffer === "function");
        if (files.length > MAX_ATTACHMENTS) {
          return new Response(JSON.stringify({ ok: false, error: `最多僅能上傳 ${MAX_ATTACHMENTS} 張圖片` }), {
            status: 400,
            headers: JSON_HEADERS,
          });
        }
        let totalBytes = 0;
        for (const f of files) {
          if (f.size === 0) continue;
          if (f.size > MAX_ATTACHMENT_BYTES) {
            return new Response(JSON.stringify({ ok: false, error: "單張圖片不可超過 4 MB" }), {
              status: 413,
              headers: JSON_HEADERS,
            });
          }
          totalBytes += f.size;
          if (totalBytes > MAX_TOTAL_ATTACHMENT_BYTES) {
            return new Response(JSON.stringify({ ok: false, error: "所有圖片總大小不可超過 24 MB" }), {
              status: 413,
              headers: JSON_HEADERS,
            });
          }
          const buf = new Uint8Array(await f.arrayBuffer());
          const detected = detectImageType(buf);
          if (!detected) {
            return new Response(JSON.stringify({ ok: false, error: "僅支援 PNG、JPEG 或 WebP 圖片檔案" }), {
              status: 400,
              headers: JSON_HEADERS,
            });
          }
          pendingImages.push({ bytes: buf, mime: detected.mime, ext: detected.ext, size: buf.byteLength });
        }
      } else {
        const raw = await request.text();
        if (raw.length > 8192) {
          return new Response(JSON.stringify({ ok: false, error: "訊息長度超過上限 (8 KB)" }), {
            status: 413,
            headers: JSON_HEADERS,
          });
        }
        try {
          data = JSON.parse(raw);
        } catch {
          return new Response(JSON.stringify({ ok: false, error: "invalid_json" }), {
            status: 400,
            headers: JSON_HEADERS,
          });
        }
      }

      // Silent honeypot drop for bots
      if (data.website_hp && String(data.website_hp).trim().length > 0) {
        return new Response(JSON.stringify({ ok: true }), { status: 200, headers: JSON_HEADERS });
      }
      const message = String(data.message || "").trim();
      if (message.length < 5 || message.length > 4000) {
        return new Response(JSON.stringify({ ok: false, error: "訊息內容需介於 5 至 4000 字" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
      }
      const category = ALLOWED_CONTACT_CATEGORIES.has(String(data.category))
        ? String(data.category)
        : "other";
      const senderName = String(data.sender_name || "").trim().slice(0, 60);
      const replyEmail = String(data.reply_email || "").trim().slice(0, 120);
      if (replyEmail && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(replyEmail)) {
        return new Response(JSON.stringify({ ok: false, error: "回覆信箱格式不正確" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
      }

      let insertedId = null;
      const nowIso = new Date().toISOString();
      if (env.DB) {
        const res = await env.DB.prepare(
          `INSERT INTO contact_messages(created_at_utc, category, sender_name, reply_email, message, status, admin_note)
           VALUES (?1, ?2, ?3, ?4, ?5, 'new', '')`
        )
          .bind(nowIso, category, senderName, replyEmail, message)
          .run();
        insertedId = res?.meta?.last_row_id ?? null;

        if (insertedId && pendingImages.length > 0 && env.PACKS_BUCKET) {
          for (const img of pendingImages) {
            const key = `contact-attachments/${insertedId}/${crypto.randomUUID()}.${img.ext}`;
            await env.PACKS_BUCKET.put(key, img.bytes, {
              httpMetadata: { contentType: img.mime },
            });
            await env.DB.prepare(
              `INSERT INTO contact_attachments(contact_id, r2_key, mime_type, size_bytes, created_at_utc)
               VALUES (?1, ?2, ?3, ?4, ?5)`
            )
              .bind(insertedId, key, img.mime, img.size, nowIso)
              .run();
          }
        }
      }

      // Non-blocking Telegram push notification (optional; active when TELEGRAM_BOT_TOKEN & TELEGRAM_CHAT_ID are set)
      const pushTask = notifyNewContactTelegram(
        env,
        { id: insertedId, category, senderName, replyEmail, message },
        pendingImages
      );
      if (ctx && typeof ctx.waitUntil === "function") {
        ctx.waitUntil(pushTask);
      }

      return new Response(
        JSON.stringify({ ok: true, id: insertedId, attachment_count: pendingImages.length }),
        { status: 201, headers: JSON_HEADERS }
      );
    }

    // 4. Opt-in user-inspected Zero-PII debug report submission (ephemeral throttle + strict numeric allowlist)
    if (request.method === "POST" && path === "/api/debug-report") {
      const allowed = await checkEphemeralRateLimit(request, 6);
      if (!allowed) {
        return new Response(JSON.stringify({ error: "rate_limited" }), {
          status: 429,
          headers: JSON_HEADERS,
        });
      }
      const raw = await request.text();
      if (raw.length > 16384) {
        return new Response(JSON.stringify({ error: "payload_too_large" }), {
          status: 413,
          headers: JSON_HEADERS,
        });
      }
      let data;
      try {
        data = JSON.parse(raw);
      } catch {
        return new Response(JSON.stringify({ error: "invalid_json" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
      }
      if (data.report_schema !== "keyboardwander-zero-pii-v1") {
        return new Response(JSON.stringify({ error: "unsupported_schema" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
      }
      const rawMetrics = (data.ime_numeric_metrics && typeof data.ime_numeric_metrics === "object")
        ? data.ime_numeric_metrics
        : {};
      const allowedMetricKeys = [
        "abi", "cold_start_us", "keystrokes", "p50_us", "p95_us", "p99_us",
        "mapped_bytes", "arena_peak", "opencc_loaded", "armor_active", "user_db_mode", "errors",
        "active_packs", "dictpatch_loaded", "ngram_loaded", "style_profile",
        "ngram_hit_rate_permille",
      ];
      const cleanMetrics = {};
      for (const k of allowedMetricKeys) {
        if (typeof rawMetrics[k] === "number" && Number.isFinite(rawMetrics[k])) {
          cleanMetrics[k] = rawMetrics[k];
        }
      }
      const rawVoiceDiag = (data.voice_diag && typeof data.voice_diag === "object" && !Array.isArray(data.voice_diag))
        ? data.voice_diag
        : null;
      const cleanVoiceDiag = rawVoiceDiag
        ? {
            engine_mode: Number(rawVoiceDiag.engine_mode || 0),
            error_code: String(rawVoiceDiag.error_code || "").slice(0, 32),
            diag: String(rawVoiceDiag.diag || "").slice(0, 128),
            errors: Number(rawVoiceDiag.errors || 0),
            ttft_ms: Number(rawVoiceDiag.ttft_ms || 0),
            rtf_x100: Number(rawVoiceDiag.rtf_x100 || 0),
            mem_pss_kb: Number(rawVoiceDiag.mem_pss_kb || 0),
            mem_dirty_kb: Number(rawVoiceDiag.mem_dirty_kb || 0),
            unloaded: Boolean(rawVoiceDiag.unloaded),
            ts_epoch_s: Number(rawVoiceDiag.ts_epoch_s || 0),
          }
        : undefined;
      const rawImeRuntime = (data.ime_runtime_diag && typeof data.ime_runtime_diag === "object" && !Array.isArray(data.ime_runtime_diag))
        ? data.ime_runtime_diag
        : null;
      const cleanImeRuntime = rawImeRuntime
        ? {
            dirty_mb_x10: Number(rawImeRuntime.dirty_mb_x10 || 0),
            peak_dirty_mb_x10: Number(rawImeRuntime.peak_dirty_mb_x10 || 0),
            gfx_mb_x10: Number(rawImeRuntime.gfx_mb_x10 || 0),
            pss_mb_x10: Number(rawImeRuntime.pss_mb_x10 || 0),
            peak_pss_mb_x10: Number(rawImeRuntime.peak_pss_mb_x10 || 0),
            cpu_pct_x10: Number(rawImeRuntime.cpu_pct_x10 || 0),
            peak_cpu_pct_x10: Number(rawImeRuntime.peak_cpu_pct_x10 || 0),
            ts_epoch_s: Number(rawImeRuntime.ts_epoch_s || 0),
          }
        : undefined;
      const rawPixelDiag = (data.pixel_board_diag && typeof data.pixel_board_diag === "object" && !Array.isArray(data.pixel_board_diag))
        ? data.pixel_board_diag
        : null;
      const allowedPixelStates = new Set(["idle", "playing", "persistent"]);
      const cleanPixelDiag = rawPixelDiag
        ? {
            enabled: Boolean(rawPixelDiag.enabled),
            dev_unlocked: Boolean(rawPixelDiag.dev_unlocked),
            duration_ms: Number(rawPixelDiag.duration_ms || 0),
            state: allowedPixelStates.has(rawPixelDiag.state) ? rawPixelDiag.state : "idle",
            loaded: Boolean(rawPixelDiag.loaded),
            has_custom_pack: Boolean(rawPixelDiag.has_custom_pack),
            item_count: Number(rawPixelDiag.item_count || 0),
            en_variant_count: Number(rawPixelDiag.en_variant_count || 0),
            total_frames: Number(rawPixelDiag.total_frames || 0),
            pack_bytes: Number(rawPixelDiag.pack_bytes || 0),
            trigger_count: Number(rawPixelDiag.trigger_count || 0),
            frame_draws: Number(rawPixelDiag.frame_draws || 0),
            last_draw_us: Number(rawPixelDiag.last_draw_us || 0),
            avg_draw_us: Number(rawPixelDiag.avg_draw_us || 0),
            max_draw_us: Number(rawPixelDiag.max_draw_us || 0),
            ts_epoch_s: Number(rawPixelDiag.ts_epoch_s || 0),
          }
        : undefined;
      const optBool = (key) =>
        typeof data[key] === "boolean" ? { [key]: data[key] } : {};
      const sanitized = {
        report_schema: "keyboardwander-zero-pii-v1",
        app_version: String(data.app_version || "unknown").slice(0, 48),
        app_version_code: Number(data.app_version_code || 0),
        android_sdk: Number(data.android_sdk || 0),
        device_manufacturer: String(data.device_manufacturer || "").slice(0, 48),
        device_model: String(data.device_model || "").slice(0, 64),
        supported_abis: String(data.supported_abis || "").slice(0, 64),
        ...optBool("zhuyin_shorthand_enabled"),
        ...optBool("zhuyin_mixed_english"),
        ...optBool("candidate_auto_collapse"),
        ...optBool("show_top_toolbar"),
        ...optBool("toolbar_auto_collapse"),
        ...optBool("clipboard_history_enabled"),
        ...optBool("zhuyin_order_tolerance"),
        ...optBool("zhuyin_segment_edit"),
        ...optBool("zhuyin_first_symbol_context_assoc"),
        pixel_board_enabled: Boolean(data.pixel_board_enabled),
        pixel_board_duration_ms: Number(data.pixel_board_duration_ms || 0),
        zipformer_ctc_installed: Boolean(data.zipformer_ctc_installed ?? data.zipformer_installed),
        firered_ctc_installed: Boolean(data.firered_ctc_installed),
        vault_mounted: Boolean(data.vault_mounted),
        vault_hw_tier: String(data.vault_hw_tier || "").slice(0, 32),
        ime_numeric_metrics: cleanMetrics,
        ...(cleanImeRuntime ? { ime_runtime_diag: cleanImeRuntime } : {}),
        ...(cleanVoiceDiag ? { voice_diag: cleanVoiceDiag } : {}),
        ...(cleanPixelDiag ? { pixel_board_diag: cleanPixelDiag } : {}),
      };
      if (env.DB) {
        await env.DB.prepare(
          `INSERT INTO debug_tickets(created_at_utc, app_version, android_sdk, device_model, payload_json, status)
           VALUES (?1, ?2, ?3, ?4, ?5, 'open')`
        )
          .bind(
            new Date().toISOString(),
            sanitized.app_version,
            sanitized.android_sdk,
            sanitized.device_model,
            JSON.stringify(sanitized)
          )
          .run();
      }
      return new Response(JSON.stringify({ ok: true }), { status: 201, headers: JSON_HEADERS });
    }

    // 4b. First-party Zero-PII anonymous section view / dwell / interaction aggregate counter
    // Privacy invariant: strictly (day_utc, section_id|event_key) integer counters — ZERO cookies, IP, UA or IDs.
    if (request.method === "POST" && path === "/api/web-metric") {
      if (!env.DB) return new Response(null, { status: 204 });
      const ok = await checkWebMetricRateLimit(request, 60);
      if (!ok) return new Response(null, { status: 204 });
      const raw = await request.text();
      if (!raw || raw.length > 4096) return new Response(null, { status: 204 });
      let body;
      try { body = JSON.parse(raw); } catch { return new Response(null, { status: 204 }); }
      const day = todayUtc();
      const stmts = [];

      if (Array.isArray(body.sections)) {
        for (const item of body.sections.slice(0, 16)) {
          const sid = String(item?.id || "");
          if (!ALLOWED_WEB_SECTIONS.has(sid)) continue;
          const v = Math.min(1, Math.max(0, Math.floor(Number(item?.v || 0))));
          const d = Math.min(180, Math.max(0, Math.floor(Number(item?.d || 0))));
          if (v === 0 && d === 0) continue;
          stmts.push(
            env.DB.prepare(
              `INSERT INTO web_section_stats_daily(day_utc, section_id, view_count, dwell_seconds)
               VALUES (?1, ?2, ?3, ?4)
               ON CONFLICT(day_utc, section_id)
               DO UPDATE SET view_count = view_count + excluded.view_count,
                             dwell_seconds = dwell_seconds + excluded.dwell_seconds`
            ).bind(day, sid, v, d)
          );
        }
      }

      if (Array.isArray(body.events)) {
        for (const ev of body.events.slice(0, 20)) {
          const key = String(ev?.k || "").toLowerCase();
          if (!isAllowedWebEventKey(key)) continue;
          const c = Math.min(20, Math.max(0, Math.floor(Number(ev?.c || 0))));
          if (c === 0) continue;
          stmts.push(
            env.DB.prepare(
              `INSERT INTO web_event_stats_daily(day_utc, event_key, hit_count)
               VALUES (?1, ?2, ?3)
               ON CONFLICT(day_utc, event_key)
               DO UPDATE SET hit_count = hit_count + excluded.hit_count`
            ).bind(day, key, c)
          );
        }
      }

      if (stmts.length > 0) {
        const exec = env.DB.batch(stmts).catch(() => {});
        if (ctx && typeof ctx.waitUntil === "function") ctx.waitUntil(exec);
        else await exec;
      }
      return new Response(null, {
        status: 204,
        headers: {
          "cache-control": "no-store",
          "x-content-type-options": "nosniff",
        },
      });
    }

    // 4c. Public iOS Wishlist (GET count + Cloudflare Turnstile sitekey when configured, else invisible SHA-256 PoW fallback)
    // Privacy invariant: ZERO IP addresses, ZERO cookies, ZERO device IDs persisted.
    if (request.method === "GET" && path === "/api/ios-wishlist") {
      let count = 0;
      if (env.DB) {
        const row = await env.DB.prepare("SELECT COUNT(*) AS cnt FROM ios_wishlist")
          .first()
          .catch(() => ({ cnt: 0 }));
        count = Number(row?.cnt || 0);
      }
      const turnstileSiteKey = env.TURNSTILE_SITE_KEY && env.TURNSTILE_SECRET_KEY
        ? String(env.TURNSTILE_SITE_KEY).trim()
        : "";
      const challenge = turnstileSiteKey ? null : await createWishChallenge(env);
      return new Response(
        JSON.stringify({ ok: true, count, turnstile_site_key: turnstileSiteKey, challenge }),
        { status: 200, headers: JSON_HEADERS },
      );
    }

    if (request.method === "POST" && path === "/api/ios-wishlist") {
      const allowed = await checkEphemeralRateLimit(request, 8);
      if (!allowed) {
        return new Response(JSON.stringify({ ok: false, error: "送出過於頻繁，請稍後再試" }), {
          status: 429,
          headers: JSON_HEADERS,
        });
      }
      const raw = await request.text();
      if (raw.length > 2048) {
        return new Response(JSON.stringify({ ok: false, error: "資料長度超過上限" }), {
          status: 413,
          headers: JSON_HEADERS,
        });
      }
      let body;
      try {
        body = JSON.parse(raw);
      } catch {
        return new Response(JSON.stringify({ ok: false, error: "資料格式錯誤" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
      }
      if (body.website_hp && String(body.website_hp).trim().length > 0) {
        const row = env.DB
          ? await env.DB.prepare("SELECT COUNT(*) AS cnt FROM ios_wishlist").first().catch(() => ({ cnt: 0 }))
          : { cnt: 0 };
        return new Response(
          JSON.stringify({ ok: true, already_wished: false, count: Number(row?.cnt || 0) }),
          { status: 200, headers: JSON_HEADERS },
        );
      }
      const contactLabel = String(body.contact_label || "").trim().slice(0, 120);
      if (contactLabel.length < 1) {
        return new Response(JSON.stringify({ ok: false, error: "請輸入暱稱、姓名或信箱" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
      }
      const turnstileActive = Boolean(env.TURNSTILE_SITE_KEY && env.TURNSTILE_SECRET_KEY);
      if (turnstileActive) {
        const tsOk = await verifyTurnstileToken(env, body.cf_turnstile_response);
        if (!tsOk) {
          return new Response(
            JSON.stringify({ ok: false, error: "Cloudflare 人機驗證未通過或已逾時，請再試一次", reset_turnstile: true }),
            { status: 400, headers: JSON_HEADERS },
          );
        }
      } else {
        const challengeOk = await verifyWishChallenge(env, body.pow_token, body.pow_number);
        if (!challengeOk) {
          const nextChallenge = await createWishChallenge(env);
          return new Response(
            JSON.stringify({ ok: false, error: "安全驗證已逾時或失敗，請再按一次送出", challenge: nextChallenge }),
            { status: 400, headers: JSON_HEADERS },
          );
        }
      }

      let alreadyWished = false;
      let count = 0;
      if (env.DB) {
        const existing = await env.DB.prepare(
          "SELECT id FROM ios_wishlist WHERE LOWER(TRIM(contact_label)) = LOWER(?1) LIMIT 1",
        )
          .bind(contactLabel)
          .first()
          .catch(() => null);
        if (existing) {
          alreadyWished = true;
        } else {
          try {
            await env.DB.prepare(
              "INSERT INTO ios_wishlist(created_at_utc, contact_label) VALUES (?1, ?2)",
            )
              .bind(new Date().toISOString(), contactLabel)
              .run();
          } catch (err) {
            if (/UNIQUE/i.test(String(err?.message || err))) {
              alreadyWished = true;
            } else {
              throw err;
            }
          }
        }
        const row = await env.DB.prepare("SELECT COUNT(*) AS cnt FROM ios_wishlist")
          .first()
          .catch(() => ({ cnt: 0 }));
        count = Number(row?.cnt || 0);
      }

      if (!alreadyWished && env.TELEGRAM_BOT_TOKEN && env.TELEGRAM_CHAT_ID) {
        const pushTask = sendTelegramText(
          env,
          `[鍵盤漫遊] 新 iOS 版本許願！\n對象：${contactLabel}\n目前累積：${count} 位`,
        ).catch(() => {});
        if (ctx && typeof ctx.waitUntil === "function") ctx.waitUntil(pushTask);
      }

      return new Response(
        JSON.stringify({ ok: true, already_wished: alreadyWished, count }),
        { status: alreadyWished ? 200 : 201, headers: JSON_HEADERS },
      );
    }

    // 5. Maintainer-only Admin APIs (Bearer constant-time auth + strict Admin Origin CORS + Zero Trust recommended)
    if (path.startsWith("/api/admin/")) {
      const adminHeaders = adminCorsHeaders(request, env);
      if (request.method === "OPTIONS") {
        return new Response(null, { status: 204, headers: adminHeaders });
      }
      if (!(await isAdminAuthorized(request, env))) {
        return new Response(JSON.stringify({ error: "unauthorized" }), {
          status: 401,
          headers: adminHeaders,
        });
      }

      // 5a. Unified overview (contacts + attachments + downloads + tickets + push status)
      if (request.method === "GET" && path === "/api/admin/overview") {
        const downloads = env.DB
          ? (await env.DB.prepare(
              `SELECT pack_id, version, SUM(download_count) AS total_downloads
               FROM pack_downloads_daily
               GROUP BY pack_id, version
               ORDER BY total_downloads DESC LIMIT 50`
            ).all()).results
          : [];
        const tickets = env.DB
          ? (await env.DB.prepare(
              `SELECT id, created_at_utc, app_version, android_sdk, device_model, payload_json, status
               FROM debug_tickets ORDER BY id DESC LIMIT 60`
            ).all()).results
          : [];
        const contacts = env.DB
          ? (await env.DB.prepare(
              `SELECT id, created_at_utc, category, sender_name, reply_email, message, status, admin_note
               FROM contact_messages ORDER BY id DESC LIMIT 120`
            ).all()).results
          : [];
        if (env.DB && contacts.length > 0) {
          const contactIds = contacts.map((c) => Number(c.id)).filter((n) => Number.isInteger(n) && n > 0);
          const attMap = new Map();
          const repMap = new Map();
          // Query attachments & replies strictly scoped to the fetched contact IDs (prevents 500-row global cliff).
          const CHUNK = 60;
          for (let i = 0; i < contactIds.length; i += CHUNK) {
            const ids = contactIds.slice(i, i + CHUNK);
            const placeholders = ids.map((_, idx) => `?${idx + 1}`).join(",");
            const atts = await env.DB.prepare(
              `SELECT id, contact_id, mime_type, size_bytes, created_at_utc
               FROM contact_attachments
               WHERE contact_id IN (${placeholders})
               ORDER BY id ASC`
            ).bind(...ids).all().catch(() => ({ results: [] }));
            for (const a of atts.results || []) {
              if (!attMap.has(a.contact_id)) attMap.set(a.contact_id, []);
              attMap.get(a.contact_id).push({
                id: a.id,
                mime_type: a.mime_type,
                size_bytes: a.size_bytes,
                url: `/api/admin/attachment/${a.id}`,
              });
            }
            const reps = await env.DB.prepare(
              `SELECT id, contact_id, to_email, subject, body, sent_via, created_at_utc
               FROM contact_replies
               WHERE contact_id IN (${placeholders})
               ORDER BY id ASC`
            ).bind(...ids).all().catch(() => ({ results: [] }));
            for (const r of reps.results || []) {
              if (!repMap.has(r.contact_id)) repMap.set(r.contact_id, []);
              repMap.get(r.contact_id).push({
                id: r.id,
                contact_id: r.contact_id,
                to_email: r.to_email,
                subject: r.subject,
                body: r.body,
                sent_via: r.sent_via,
                created_at_utc: r.created_at_utc,
              });
            }
          }
          for (const c of contacts) {
            c.attachments = attMap.get(c.id) || [];
            c.replies = repMap.get(c.id) || [];
          }
        }
        const iosWishRows = env.DB
          ? (await env.DB.prepare(
              `SELECT id, created_at_utc, contact_label
               FROM ios_wishlist ORDER BY id DESC LIMIT 200`
            ).all().catch(() => ({ results: [] }))).results
          : [];
        const iosWishCountRow = env.DB
          ? await env.DB.prepare(`SELECT COUNT(*) AS cnt FROM ios_wishlist`).first().catch(() => ({ cnt: 0 }))
          : { cnt: 0 };
        const ios_wishlist_count = Number(iosWishCountRow?.cnt || 0);
        const push_configured = Boolean(env.TELEGRAM_BOT_TOKEN && env.TELEGRAM_CHAT_ID);
        const email_configured = Boolean(env.RESEND_API_KEY);
        const email_from_address = (env.RESEND_REPLY_TO || "keyboardwander@kiliancraft.com").trim();
        return new Response(
          JSON.stringify({
            downloads,
            tickets,
            contacts,
            ios_wishlist: iosWishRows,
            ios_wishlist_count,
            push_configured,
            email_configured,
            email_from_address,
          }),
          {
            status: 200,
            headers: adminHeaders,
          }
        );
      }

      // 5a1. Delete an iOS wishlist entry (honors privacy.html user deletion request promise)
      const wishDeleteMatch = request.method === "DELETE" && path.match(/^\/api\/admin\/ios-wishlist\/(\d+)$/);
      if (wishDeleteMatch) {
        const wishId = Number(wishDeleteMatch[1]);
        if (!Number.isSafeInteger(wishId) || wishId <= 0) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_id" }), {
            status: 400,
            headers: adminHeaders,
          });
        }
        if (!env.DB) {
          return new Response(JSON.stringify({ ok: false, error: "db_not_configured" }), {
            status: 500,
            headers: adminHeaders,
          });
        }
        const existing = await env.DB.prepare(
          `SELECT id FROM ios_wishlist WHERE id = ?1`
        ).bind(wishId).first();
        if (!existing) {
          return new Response(JSON.stringify({ ok: false, error: "not_found" }), {
            status: 404,
            headers: adminHeaders,
          });
        }
        await env.DB.prepare(`DELETE FROM ios_wishlist WHERE id = ?1`).bind(wishId).run();
        const countRow = await env.DB.prepare(`SELECT COUNT(*) AS cnt FROM ios_wishlist`)
          .first()
          .catch(() => ({ cnt: 0 }));
        return new Response(
          JSON.stringify({
            ok: true,
            deleted_id: wishId,
            remaining_count: Number(countRow?.cnt || 0),
          }),
          { status: 200, headers: adminHeaders },
        );
      }

      // 5a2. Serve private contact attachment image (admin-only, never exposed on public /packs/)
      if (request.method === "GET" && path.startsWith("/api/admin/attachment/")) {
        const attId = Number(path.slice("/api/admin/attachment/".length));
        if (!Number.isInteger(attId) || attId <= 0 || !env.DB || !env.PACKS_BUCKET) {
          return new Response(JSON.stringify({ error: "invalid_attachment" }), {
            status: 400,
            headers: adminHeaders,
          });
        }
        const row = await env.DB.prepare(
          `SELECT r2_key, mime_type FROM contact_attachments WHERE id = ?1`
        ).bind(attId).first();
        if (!row || !row.r2_key || !String(row.r2_key).startsWith("contact-attachments/")) {
          return new Response(JSON.stringify({ error: "not_found" }), {
            status: 404,
            headers: adminHeaders,
          });
        }
        const obj = await env.PACKS_BUCKET.get(row.r2_key);
        if (!obj) {
          return new Response(JSON.stringify({ error: "object_missing" }), {
            status: 404,
            headers: adminHeaders,
          });
        }
        return new Response(obj.body, {
          status: 200,
          headers: {
            "content-type": row.mime_type || "application/octet-stream",
            "cache-control": "private, no-store",
            "x-content-type-options": "nosniff",
            "content-security-policy": "sandbox; default-src 'none'",
          },
        });
      }

      // 5a3. Test Telegram push notification
      if (request.method === "POST" && path === "/api/admin/test-push") {
        const res = await sendTelegramText(
          env,
          `[鍵盤漫遊] 後台主動推播測試成功！\n時間：${new Date().toISOString()}`
        );
        return new Response(JSON.stringify({ ok: res.sent, ...res }), {
          status: res.sent ? 200 : 400,
          headers: adminHeaders,
        });
      }

      // 5a4. First-party Zero-PII website heat stats (section views, dwell seconds & interactions)
      if (request.method === "GET" && path === "/api/admin/web-stats") {
        const rawDays = Number(url.searchParams.get("days") || 30);
        const days = rawDays === 7 ? 7 : rawDays === 90 ? 90 : 30;
        const sinceDate = new Date(Date.now() - (days - 1) * 86400_000).toISOString().slice(0, 10);
        if (!env.DB) {
          return new Response(JSON.stringify({ days, since: sinceDate, sections: [], events: [], daily: [], totals: { page_views: 0, section_views: 0, dwell_seconds: 0, event_hits: 0 } }), {
            status: 200,
            headers: adminHeaders,
          });
        }
        const [secRes, evRes, dayRes] = await Promise.all([
          env.DB.prepare(
            `SELECT section_id, SUM(view_count) AS views, SUM(dwell_seconds) AS dwell_seconds
             FROM web_section_stats_daily
             WHERE day_utc >= ?1
             GROUP BY section_id
             ORDER BY dwell_seconds DESC, views DESC`
          ).bind(sinceDate).all().catch(() => ({ results: [] })),
          env.DB.prepare(
            `SELECT event_key, SUM(hit_count) AS hits
             FROM web_event_stats_daily
             WHERE day_utc >= ?1
             GROUP BY event_key
             ORDER BY hits DESC
             LIMIT 30`
          ).bind(sinceDate).all().catch(() => ({ results: [] })),
          env.DB.prepare(
            `SELECT day_utc,
                    SUM(CASE WHEN section_id = 'page_home' THEN view_count ELSE 0 END) AS page_views,
                    SUM(CASE WHEN section_id != 'page_home' THEN view_count ELSE 0 END) AS section_views,
                    SUM(dwell_seconds) AS dwell_seconds
             FROM web_section_stats_daily
             WHERE day_utc >= ?1
             GROUP BY day_utc
             ORDER BY day_utc DESC
             LIMIT 90`
          ).bind(sinceDate).all().catch(() => ({ results: [] })),
        ]);

        const sections = (secRes.results || []).map((r) => {
          const views = Number(r.views || 0);
          const dwell = Number(r.dwell_seconds || 0);
          return {
            section_id: r.section_id,
            views,
            dwell_seconds: dwell,
            avg_dwell_sec: views > 0 ? Math.round((dwell / views) * 10) / 10 : 0,
          };
        });
        const events = (evRes.results || []).map((r) => ({
          event_key: r.event_key,
          hits: Number(r.hits || 0),
        }));
        const daily = (dayRes.results || []).map((r) => ({
          day_utc: r.day_utc,
          page_views: Number(r.page_views || 0),
          section_views: Number(r.section_views || 0),
          dwell_seconds: Number(r.dwell_seconds || 0),
        }));
        const totals = {
          page_views: sections.find((s) => s.section_id === "page_home")?.views || 0,
          section_views: sections.filter((s) => s.section_id !== "page_home").reduce((a, b) => a + b.views, 0),
          dwell_seconds: sections.reduce((a, b) => a + b.dwell_seconds, 0),
          event_hits: events.reduce((a, b) => a + b.hits, 0),
        };
        return new Response(JSON.stringify({ days, since: sinceDate, sections, events, daily, totals }), {
          status: 200,
          headers: adminHeaders,
        });
      }

      // 5b0. Send official-mailbox reply via Resend API & record in contact_replies
      const replyMatch = request.method === "POST" && path.match(/^\/api\/admin\/contact\/(\d+)\/reply$/);
      if (replyMatch) {
        const id = Number(replyMatch[1]);
        if (!Number.isInteger(id) || id <= 0 || !env.DB) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_id" }), {
            status: 400,
            headers: adminHeaders,
          });
        }
        const body = await request.json().catch(() => null);
        if (!body) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_json" }), {
            status: 400,
            headers: adminHeaders,
          });
        }
        const contact = await env.DB.prepare(
          `SELECT id, reply_email, sender_name FROM contact_messages WHERE id = ?1`
        ).bind(id).first();
        if (!contact) {
          return new Response(JSON.stringify({ ok: false, error: "not_found" }), {
            status: 404,
            headers: adminHeaders,
          });
        }
        const toEmail = String(body.to_email || contact.reply_email || "").trim();
        if (!toEmail || toEmail.length > 160 || !/^[^\s@<>]+@[^\s@<>]+\.[^\s@<>]+$/.test(toEmail)) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_recipient_email" }), {
            status: 400,
            headers: adminHeaders,
          });
        }
        const subject = String(body.subject || "").replace(/[\r\n]+/g, " ").trim().slice(0, 200);
        const replyBody = String(body.body || "").trim().slice(0, 5000);
        if (!subject || !replyBody) {
          return new Response(JSON.stringify({ ok: false, error: "empty_subject_or_body" }), {
            status: 400,
            headers: adminHeaders,
          });
        }
        const nextStatus = ALLOWED_CONTACT_STATUSES.has(String(body.next_status))
          ? String(body.next_status)
          : "replied";
        if (!env.RESEND_API_KEY) {
          return new Response(
            JSON.stringify({
              ok: false,
              error: "resend_not_configured",
              hint: "請先於 Worker 設定 RESEND_API_KEY（或先使用 Gmail 網頁回覆）",
            }),
            { status: 400, headers: adminHeaders }
          );
        }
        const fromAddr = (
          env.RESEND_FROM_EMAIL || "鍵盤漫遊 Keyboard-Wander <keyboardwander@kiliancraft.com>"
        ).trim();
        const replyToAddr = (env.RESEND_REPLY_TO || "keyboardwander@kiliancraft.com").trim();
        let resendRes;
        let resendText = "";
        try {
          resendRes = await fetch("https://api.resend.com/emails", {
            method: "POST",
            headers: {
              authorization: `Bearer ${env.RESEND_API_KEY}`,
              "content-type": "application/json",
            },
            body: JSON.stringify({
              from: fromAddr,
              to: [toEmail],
              reply_to: replyToAddr,
              subject,
              text: replyBody,
            }),
          });
          resendText = await resendRes.text();
        } catch (err) {
          return new Response(
            JSON.stringify({
              ok: false,
              error: "resend_network_error",
              detail: String(err?.message || err).slice(0, 240),
            }),
            { status: 502, headers: adminHeaders }
          );
        }
        let resendJson = {};
        try {
          resendJson = resendText ? JSON.parse(resendText) : {};
        } catch {}
        if (!resendRes.ok) {
          const detail = String(resendJson?.message || resendJson?.error || resendText || `HTTP ${resendRes.status}`).slice(0, 300);
          return new Response(
            JSON.stringify({
              ok: false,
              error: "resend_error",
              status: resendRes.status,
              detail,
            }),
            { status: 502, headers: adminHeaders }
          );
        }
        const providerMsgId = String(resendJson?.id || "").slice(0, 120);
        const nowIso = new Date().toISOString();
        const insertRes = await env.DB.prepare(
          `INSERT INTO contact_replies (contact_id, to_email, subject, body, sent_via, provider_msg_id, created_at_utc)
           VALUES (?1, ?2, ?3, ?4, 'resend', ?5, ?6)`
        ).bind(id, toEmail, subject, replyBody, providerMsgId, nowIso).run();
        await env.DB.prepare(
          `UPDATE contact_messages SET status = ?1 WHERE id = ?2`
        ).bind(nextStatus, id).run();
        const replyRecord = {
          id: Number(insertRes?.meta?.last_row_id || 0),
          contact_id: id,
          to_email: toEmail,
          subject,
          body: replyBody,
          sent_via: "resend",
          created_at_utc: nowIso,
        };
        return new Response(JSON.stringify({ ok: true, reply: replyRecord, status: nextStatus }), {
          status: 200,
          headers: adminHeaders,
        });
      }

      // 5b. Update contact message status / note
      if (request.method === "PATCH" && path.startsWith("/api/admin/contact/")) {
        const id = Number(path.slice("/api/admin/contact/".length));
        if (!Number.isInteger(id) || id <= 0) {
          return new Response(JSON.stringify({ error: "invalid_id" }), { status: 400, headers: adminHeaders });
        }
        const body = await request.json().catch(() => null);
        if (!body) {
          return new Response(JSON.stringify({ error: "invalid_json" }), { status: 400, headers: adminHeaders });
        }
        const status = ALLOWED_CONTACT_STATUSES.has(String(body.status)) ? String(body.status) : "new";
        const note = String(body.admin_note || "").slice(0, 500);
        if (env.DB) {
          await env.DB.prepare(
            `UPDATE contact_messages SET status = ?1, admin_note = ?2 WHERE id = ?3`
          ).bind(status, note, id).run();
        }
        return new Response(JSON.stringify({ ok: true }), { status: 200, headers: adminHeaders });
      }

      // 5c. Update debug ticket status
      if (request.method === "PATCH" && path.startsWith("/api/admin/ticket/")) {
        const id = Number(path.slice("/api/admin/ticket/".length));
        if (!Number.isInteger(id) || id <= 0) {
          return new Response(JSON.stringify({ error: "invalid_id" }), { status: 400, headers: adminHeaders });
        }
        const body = await request.json().catch(() => null);
        const status = ALLOWED_TICKET_STATUSES.has(String(body?.status)) ? String(body.status) : "open";
        if (env.DB) {
          await env.DB.prepare(`UPDATE debug_tickets SET status = ?1 WHERE id = ?2`).bind(status, id).run();
        }
        return new Response(JSON.stringify({ ok: true }), { status: 200, headers: adminHeaders });
      }

      // 5d0. List uploaded kw-pixel-v1 packs from R2 (paginated, customMetadata fast-path to avoid N+1 fan-out)
      if (request.method === "GET" && path === "/api/admin/pixel-packs") {
        if (!env.PACKS_BUCKET) {
          return new Response(JSON.stringify({ packs: [] }), { status: 200, headers: adminHeaders });
        }
        const entries = [];
        let cursor = undefined;
        let page = 0;
        const MAX_PAGES = 10;
        do {
          const listed = await env.PACKS_BUCKET.list({
            prefix: "pixel-packs/items/",
            limit: 100,
            cursor,
            include: ["customMetadata"],
          });
          if (Array.isArray(listed?.objects)) {
            entries.push(...listed.objects);
          }
          cursor = listed?.truncated ? listed.cursor : undefined;
          page += 1;
        } while (cursor && page < MAX_PAGES);

        const packs = [];
        const legacyEntries = [];
        for (const entry of entries) {
          const inlineMeta = entry?.customMetadata?.meta_json;
          if (inlineMeta) {
            try {
              const parsed = JSON.parse(inlineMeta);
              if (parsed && typeof parsed === "object") {
                packs.push(parsed);
                continue;
              }
            } catch {}
          }
          legacyEntries.push(entry);
        }
        // Legacy fallback (entries written before meta_json customMetadata): bounded concurrency & capped below subrequest limit
        const legacySlice = legacyEntries.slice(0, 40);
        const BATCH_SIZE = 10;
        for (let i = 0; i < legacySlice.length; i += BATCH_SIZE) {
          const batch = legacySlice.slice(i, i + BATCH_SIZE);
          const loaded = await Promise.all(
            batch.map(async (entry) => {
              const obj = await env.PACKS_BUCKET.get(entry.key);
              return obj ? obj.json().catch(() => null) : null;
            })
          );
          for (const item of loaded) {
            if (item) packs.push(item);
          }
        }
        packs.sort((a, b) => String(b.uploaded_at_utc || "").localeCompare(String(a.uploaded_at_utc || "")));
        return new Response(JSON.stringify({ packs, truncated: Boolean(cursor) || legacyEntries.length > legacySlice.length }), {
          status: 200,
          headers: adminHeaders,
        });
      }

      // 5d1. Validate & immutably upload declarative kw-pixel-v1 pack to R2 for developer-mode opt-in push
      if (request.method === "POST" && path === "/api/admin/pixel-pack") {
        if (!env.PACKS_BUCKET) {
          return new Response(JSON.stringify({ ok: false, error: "r2_not_bound" }), { status: 500, headers: adminHeaders });
        }
        const raw = await request.text();
        const rawBytes = new TextEncoder().encode(raw);
        if (rawBytes.length === 0) {
          return new Response(JSON.stringify({ ok: false, error: "empty_pixel_pack" }), { status: 400, headers: adminHeaders });
        }
        if (rawBytes.length > 1048576) {
          return new Response(JSON.stringify({ ok: false, error: "pixel_pack_too_large" }), { status: 413, headers: adminHeaders });
        }
        let pack;
        try {
          pack = JSON.parse(raw);
        } catch {
          return new Response(JSON.stringify({ ok: false, error: "invalid_json" }), { status: 400, headers: adminHeaders });
        }
        const allowedRootKeys = new Set(["schema", "pack_id", "version", "title", "description", "author", "license", "safety_tier", "default_grid", "items"]);
        const allowedGridKeys = new Set(["cols", "rows"]);
        const allowedItemKeys = new Set(["id", "name", "category", "triggers", "cols", "rows", "fps", "duration_ms", "loop", "pixel_style", "palette", "frames", "camera", "en_variant"]);
        const allowedCameraKeys = new Set(["loop", "keyframes"]);
        const allowedCameraKfKeys = new Set(["at_ms", "cx", "cy", "zoom"]);
        const allowedVariantKeys = new Set(["cols", "rows", "frames"]);
        const PALETTE_SYM_RE = /^[A-Za-z0-9!@$%^&*+=?_~-]$/;
        const MAX_PALETTE_COLORS = 64;
        const MAX_COLS = 96;
        const MAX_ROWS = 96;
        const MAX_FRAME_CELLS = 4096;
        const allowedCategories = new Set(["greeting", "festival", "yijing", "mood", "food", "custom"]);
        const allowedStyles = new Set(["lcd_square", "lcd_round", "matrix_dot"]);

        if (!pack || typeof pack !== "object" || Array.isArray(pack)) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_root_object" }), { status: 400, headers: adminHeaders });
        }
        for (const k of Object.keys(pack)) {
          if (!allowedRootKeys.has(k)) {
            return new Response(JSON.stringify({ ok: false, error: `unexpected_root_key:${k}` }), { status: 400, headers: adminHeaders });
          }
        }
        const packId = typeof pack.pack_id === "string" ? pack.pack_id : "";
        const version = typeof pack.version === "string" ? pack.version : "";
        const title = typeof pack.title === "string" ? pack.title : "";
        if (
          pack.schema !== "kw-pixel-v1" ||
          packId !== packId.trim() || !/^[a-z0-9][a-z0-9-]{1,47}$/.test(packId) ||
          version !== version.trim() || !/^[0-9]+\.[0-9]+\.[0-9]+$/.test(version) ||
          !title || title !== title.trim() || title.length > 64 ||
          !Array.isArray(pack.items) || pack.items.length === 0 || pack.items.length > 200
        ) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_kw_pixel_v1_schema" }), { status: 400, headers: adminHeaders });
        }
        if (pack.description !== undefined && (typeof pack.description !== "string" || pack.description.length > 200)) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_description" }), { status: 400, headers: adminHeaders });
        }
        if (pack.author !== undefined && (typeof pack.author !== "string" || pack.author.length > 48)) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_author" }), { status: 400, headers: adminHeaders });
        }
        if (pack.license !== undefined && (typeof pack.license !== "string" || pack.license.length > 48)) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_license" }), { status: 400, headers: adminHeaders });
        }
        if (pack.default_grid !== undefined) {
          if (!pack.default_grid || typeof pack.default_grid !== "object" || Array.isArray(pack.default_grid)) {
            return new Response(JSON.stringify({ ok: false, error: "invalid_default_grid" }), { status: 400, headers: adminHeaders });
          }
          for (const k of Object.keys(pack.default_grid)) {
            if (!allowedGridKeys.has(k)) {
              return new Response(JSON.stringify({ ok: false, error: `unexpected_grid_key:${k}` }), { status: 400, headers: adminHeaders });
            }
          }
          const gc = pack.default_grid.cols;
          const gr = pack.default_grid.rows;
          if (!Number.isInteger(gc) || gc < 3 || gc > MAX_COLS || !Number.isInteger(gr) || gr < 3 || gr > MAX_ROWS || gc * gr > MAX_FRAME_CELLS) {
            return new Response(JSON.stringify({ ok: false, error: "invalid_default_grid_bounds" }), { status: 400, headers: adminHeaders });
          }
        }
        const seenIds = new Set();
        for (const item of pack.items) {
          if (!item || typeof item !== "object" || Array.isArray(item)) {
            return new Response(JSON.stringify({ ok: false, error: "invalid_item_object" }), { status: 400, headers: adminHeaders });
          }
          for (const k of Object.keys(item)) {
            if (!allowedItemKeys.has(k)) {
              return new Response(JSON.stringify({ ok: false, error: `unexpected_item_key:${k}` }), { status: 400, headers: adminHeaders });
            }
          }
          const itemId = typeof item.id === "string" ? item.id : "";
          const itemName = typeof item.name === "string" ? item.name : "";
          if (
            itemId !== itemId.trim() || !/^[a-z0-9_]{1,48}$/.test(itemId) || seenIds.has(itemId) ||
            !itemName || itemName !== itemName.trim() || itemName.length > 48
          ) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_item_identity:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          seenIds.add(itemId);
          if (item.category !== undefined && !allowedCategories.has(item.category)) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_category:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          if (item.fps !== undefined && (!Number.isInteger(item.fps) || item.fps < 1 || item.fps > 12)) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_fps:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          if (item.duration_ms !== undefined && (!Number.isInteger(item.duration_ms) || item.duration_ms < 600 || item.duration_ms > 60000)) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_duration:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          if (item.loop !== undefined && typeof item.loop !== "boolean") {
            return new Response(JSON.stringify({ ok: false, error: `invalid_loop:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          if (item.pixel_style !== undefined && !allowedStyles.has(item.pixel_style)) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_pixel_style:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          if (!Array.isArray(item.triggers) || item.triggers.length < 1 || item.triggers.length > 16) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_triggers:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          const seenTrigs = new Set();
          for (const t of item.triggers) {
            if (typeof t !== "string" || t !== t.trim() || t.length < 1 || t.length > 16 || seenTrigs.has(t)) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_trigger_entry:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            seenTrigs.add(t);
          }
          const cols = item.cols;
          const rows = item.rows;
          if (
            !Number.isInteger(cols) || cols < 3 || cols > MAX_COLS ||
            !Number.isInteger(rows) || rows < 3 || rows > MAX_ROWS ||
            cols * rows > MAX_FRAME_CELLS ||
            !Array.isArray(item.frames) || item.frames.length < 1 || item.frames.length > 16
          ) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_item_bounds:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          const paletteKeys = new Set();
          if (item.palette !== undefined) {
            const pal = item.palette;
            if (!pal || typeof pal !== "object" || Array.isArray(pal)) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_palette:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            const pEntries = Object.entries(pal);
            if (pEntries.length < 1 || pEntries.length > MAX_PALETTE_COLORS) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_palette_size:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            for (const [sym, colorIdx] of pEntries) {
              if (!PALETTE_SYM_RE.test(sym) || !Number.isInteger(colorIdx) || colorIdx < 0 || colorIdx > 255) {
                return new Response(JSON.stringify({ ok: false, error: `invalid_palette_entry:${itemId}:${sym}` }), { status: 400, headers: adminHeaders });
              }
              paletteKeys.add(sym);
            }
          }
          const isValidRowChars = (rowStr) => {
            for (let ci = 0; ci < rowStr.length; ci++) {
              const ch = rowStr[ci];
              if (ch !== "." && ch !== "#" && !paletteKeys.has(ch)) return false;
            }
            return true;
          };
          for (const frame of item.frames) {
            if (!Array.isArray(frame) || frame.length !== rows) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_frame_rows:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            for (const row of frame) {
              if (typeof row !== "string" || row.length !== cols || !isValidRowChars(row)) {
                return new Response(JSON.stringify({ ok: false, error: `invalid_frame_chars:${itemId}` }), { status: 400, headers: adminHeaders });
              }
            }
          }
          if (item.camera !== undefined) {
            const cam = item.camera;
            if (!cam || typeof cam !== "object" || Array.isArray(cam)) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_camera:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            for (const k of Object.keys(cam)) {
              if (!allowedCameraKeys.has(k)) {
                return new Response(JSON.stringify({ ok: false, error: `unexpected_camera_key:${itemId}:${k}` }), { status: 400, headers: adminHeaders });
              }
            }
            if (cam.loop !== undefined && typeof cam.loop !== "boolean") {
              return new Response(JSON.stringify({ ok: false, error: `invalid_camera_loop:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            if (!Array.isArray(cam.keyframes) || cam.keyframes.length < 2 || cam.keyframes.length > 12) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_camera_keyframes:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            let prevAt = -1;
            for (const kf of cam.keyframes) {
              if (!kf || typeof kf !== "object" || Array.isArray(kf)) {
                return new Response(JSON.stringify({ ok: false, error: `invalid_camera_kf:${itemId}` }), { status: 400, headers: adminHeaders });
              }
              for (const k of Object.keys(kf)) {
                if (!allowedCameraKfKeys.has(k)) {
                  return new Response(JSON.stringify({ ok: false, error: `unexpected_camera_kf_key:${itemId}:${k}` }), { status: 400, headers: adminHeaders });
                }
              }
              if (
                !Number.isInteger(kf.at_ms) || kf.at_ms < 0 || kf.at_ms > 60000 || kf.at_ms < prevAt ||
                typeof kf.cx !== "number" || !Number.isFinite(kf.cx) || kf.cx < 0 || kf.cx > 1 ||
                typeof kf.cy !== "number" || !Number.isFinite(kf.cy) || kf.cy < 0 || kf.cy > 1 ||
                typeof kf.zoom !== "number" || !Number.isFinite(kf.zoom) || kf.zoom < 1 || kf.zoom > 8
              ) {
                return new Response(JSON.stringify({ ok: false, error: `invalid_camera_kf_bounds:${itemId}` }), { status: 400, headers: adminHeaders });
              }
              prevAt = kf.at_ms;
            }
          }
          if (item.en_variant !== undefined) {
            const ev = item.en_variant;
            if (!ev || typeof ev !== "object" || Array.isArray(ev)) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_en_variant:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            for (const k of Object.keys(ev)) {
              if (!allowedVariantKeys.has(k)) {
                return new Response(JSON.stringify({ ok: false, error: `unexpected_en_variant_key:${itemId}:${k}` }), { status: 400, headers: adminHeaders });
              }
            }
            if (
              !Number.isInteger(ev.cols) || ev.cols < 3 || ev.cols > MAX_COLS ||
              !Number.isInteger(ev.rows) || ev.rows < 3 || ev.rows > MAX_ROWS ||
              ev.cols * ev.rows > MAX_FRAME_CELLS ||
              !Array.isArray(ev.frames) || ev.frames.length < 1 || ev.frames.length > 16
            ) {
              return new Response(JSON.stringify({ ok: false, error: `invalid_en_variant_bounds:${itemId}` }), { status: 400, headers: adminHeaders });
            }
            for (const frame of ev.frames) {
              if (!Array.isArray(frame) || frame.length !== ev.rows) {
                return new Response(JSON.stringify({ ok: false, error: `invalid_en_variant_frame_rows:${itemId}` }), { status: 400, headers: adminHeaders });
              }
              for (const row of frame) {
                if (typeof row !== "string" || row.length !== ev.cols || !isValidRowChars(row)) {
                  return new Response(JSON.stringify({ ok: false, error: `invalid_en_variant_frame_chars:${itemId}` }), { status: 400, headers: adminHeaders });
                }
              }
            }
          }
        }
        const declaredLicense = typeof pack.license === "string" ? pack.license.trim() : "";
        if (!ALLOWED_PIXEL_PACK_LICENSES.has(declaredLicense)) {
          return new Response(
            JSON.stringify({
              ok: false,
              error: "invalid_or_missing_permissive_license",
              allowed_licenses: Array.from(ALLOWED_PIXEL_PACK_LICENSES),
            }),
            { status: 400, headers: adminHeaders }
          );
        }
        const shaBuf = await crypto.subtle.digest("SHA-512", rawBytes);
        const sha512 = Array.from(new Uint8Array(shaBuf)).map((b) => b.toString(16).padStart(2, "0")).join("");
        const blake3_512 = blake3Hex512(rawBytes);
        const r2Key = `packs/pixel/${packId}-v${version}.kwpixel.json`;
        const metaKey = `pixel-packs/items/${packId}@${version}.json`;
        const existingHead = await env.PACKS_BUCKET.head(r2Key);
        if (existingHead) {
          const prevSha = String(existingHead.customMetadata?.sha512 || "");
          // Fail-closed immutability: reject both hash mismatch and legacy objects missing sha512 metadata.
          if (!prevSha || prevSha !== sha512) {
            return new Response(
              JSON.stringify({ ok: false, error: "version_already_published_immutable", existing_sha512: prevSha || null }),
              { status: 409, headers: adminHeaders }
            );
          }
          const prevMetaObj = await env.PACKS_BUCKET.get(metaKey);
          const prevMeta = prevMetaObj ? await prevMetaObj.json().catch(() => null) : null;
          if (prevMeta) {
            return new Response(JSON.stringify({ ok: true, idempotent: true, ...prevMeta, manifest_entry: prevMeta }), {
              status: 200,
              headers: adminHeaders,
            });
          }
        }
        const downloadUrl = `https://${env.PUBLIC_DOMAIN || "keyboardwander.kiliancraft.com"}/${r2Key}`;
        const declaredSafetyTierRaw = typeof pack.safety_tier === "string" ? pack.safety_tier.trim().toLowerCase() : "";
        if (declaredSafetyTierRaw && declaredSafetyTierRaw !== "safe" && declaredSafetyTierRaw !== "warn" && declaredSafetyTierRaw !== "risk") {
          return new Response(
            JSON.stringify({ ok: false, error: "invalid_safety_tier", allowed_tiers: ["safe", "warn", "risk"] }),
            { status: 400, headers: adminHeaders }
          );
        }
        const declaredSafetyTier = declaredSafetyTierRaw || "unspecified";
        const manifestEntry = {
          pack_id: packId,
          category: "pixel_pack",
          version,
          title,
          license: declaredLicense,
          safety_tier: declaredSafetyTier,
          size_bytes: rawBytes.length,
          sha512,
          blake3_512,
          download_url: downloadUrl,
          target_flag: "pixel_board_dev",
          uploaded_at_utc: new Date().toISOString(),
        };
        if (!existingHead) {
          // Conditional write eliminates TOCTOU overwrite race on concurrent uploads of the same pack_id + version.
          const putResult = await env.PACKS_BUCKET.put(r2Key, rawBytes, {
            onlyIf: { etagDoesNotMatch: "*" },
            httpMetadata: { contentType: "application/json; charset=utf-8" },
            customMetadata: { sha512, blake3_512, pack_id: packId, version, safety_tier: declaredSafetyTier },
          });
          if (!putResult) {
            const racedHead = await env.PACKS_BUCKET.head(r2Key);
            const racedSha = String(racedHead?.customMetadata?.sha512 || "");
            if (!racedSha || racedSha !== sha512) {
              return new Response(
                JSON.stringify({ ok: false, error: "version_already_published_immutable", existing_sha512: racedSha || null }),
                { status: 409, headers: adminHeaders }
              );
            }
            const racedMetaObj = await env.PACKS_BUCKET.get(metaKey);
            const racedMeta = racedMetaObj ? await racedMetaObj.json().catch(() => null) : null;
            if (racedMeta) {
              return new Response(JSON.stringify({ ok: true, idempotent: true, ...racedMeta, manifest_entry: racedMeta }), {
                status: 200,
                headers: adminHeaders,
              });
            }
          }
        }
        const metaJson = JSON.stringify(manifestEntry);
        await env.PACKS_BUCKET.put(metaKey, metaJson, {
          httpMetadata: { contentType: "application/json; charset=utf-8" },
          customMetadata: { meta_json: metaJson },
        });
        return new Response(JSON.stringify({ ok: true, ...manifestEntry, manifest_entry: manifestEntry }), {
          status: 200,
          headers: adminHeaders,
        });
      }

      // 5c-2. Pixel Animation Catalog DB (D1) — browse, edit, safety_tier (safe/warn/risk), selected_for_release, build pack
      const parseSafetyTierStrict = (raw) => {
        const v = String(raw ?? "").trim().toLowerCase();
        return v === "safe" || v === "warn" || v === "risk" ? v : null;
      };
      const normalizeSafetyTier = (raw) => parseSafetyTierStrict(raw) || "safe";

      if (request.method === "GET" && path === "/api/admin/pixel-catalog") {
        const res = await env.DB.prepare(
          `SELECT item_id, name, category, group_tag, safety_tier, selected_for_release, sort_order,
                  zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json, updated_at_utc
             FROM pixel_catalog_items
            ORDER BY sort_order ASC, item_id ASC
            LIMIT 250`
        ).all();
        const items = (res.results || []).map((r) => {
          let parsed = null;
          try { parsed = JSON.parse(r.item_json); } catch {}
          return {
            item_id: r.item_id,
            name: r.name,
            category: r.category,
            group_tag: r.group_tag,
            safety_tier: normalizeSafetyTier(r.safety_tier),
            selected_for_release: Number(r.selected_for_release || 0) === 1,
            sort_order: Number(r.sort_order || 100),
            zh_cols: Number(r.zh_cols || 0),
            zh_rows: Number(r.zh_rows || 0),
            en_cols: Number(r.en_cols || 0),
            en_rows: Number(r.en_rows || 0),
            frame_count: Number(r.frame_count || 1),
            duration_ms: Number(r.duration_ms || 3000),
            updated_at_utc: r.updated_at_utc,
            item: parsed,
          };
        });
        return new Response(JSON.stringify({ ok: true, items }), { status: 200, headers: adminHeaders });
      }

      if (request.method === "POST" && path === "/api/admin/pixel-catalog/bulk-upsert") {
        let body;
        try { body = await request.json(); } catch {
          return new Response(JSON.stringify({ ok: false, error: "invalid_json" }), { status: 400, headers: adminHeaders });
        }
        const entries = Array.isArray(body?.items) ? body.items : [];
        if (entries.length === 0 || entries.length > 200) {
          return new Response(JSON.stringify({ ok: false, error: "invalid_items_count" }), { status: 400, headers: adminHeaders });
        }
        const overwriteSel = body?.overwrite_selection === true;
        const overwriteSafety = body?.overwrite_safety === true;
        const overwriteGroup = body?.overwrite_group === true;
        const overwriteSort = body?.overwrite_sort === true;
        const nowIso = new Date().toISOString();
        const stmts = [];
        for (let i = 0; i < entries.length; i++) {
          const entry = entries[i];
          const item = entry?.item && typeof entry.item === "object" ? entry.item : entry;
          const itemId = typeof item?.id === "string" ? item.id.trim() : "";
          const name = typeof item?.name === "string" ? item.name.trim() : "";
          if (!/^[a-z0-9_]{1,48}$/.test(itemId) || !name || name.length > 48 || !Array.isArray(item.frames) || item.frames.length < 1 || item.frames.length > 16) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_catalog_item:${itemId || i}` }), { status: 400, headers: adminHeaders });
          }
          const zhCols = Number(item.cols || 0);
          const zhRows = Number(item.rows || 0);
          const enCols = Number(item.en_variant?.cols || 0);
          const enRows = Number(item.en_variant?.rows || 0);
          const frameCount = item.frames.length;
          const durationMs = Number(item.duration_ms || 3000);
          const category = typeof item.category === "string" ? item.category.slice(0, 24) : "custom";
          const groupTag = String(entry?.group_tag || body?.group_tag || category).trim().slice(0, 32) || "custom";
          const rawSafetyTier = entry?.safety_tier !== undefined ? entry.safety_tier : body?.safety_tier;
          const safetyTier = rawSafetyTier === undefined ? "safe" : parseSafetyTierStrict(rawSafetyTier);
          if (!safetyTier) {
            return new Response(JSON.stringify({ ok: false, error: `invalid_safety_tier:${itemId}` }), { status: 400, headers: adminHeaders });
          }
          const sortOrder = Number.isInteger(entry?.sort_order) ? entry.sort_order : (i + 1) * 10;
          const selVal = entry?.selected_for_release ? 1 : 0;
          const itemJson = JSON.stringify(item);
          if (itemJson.length > 65536) {
            return new Response(JSON.stringify({ ok: false, error: `item_too_large:${itemId}` }), { status: 413, headers: adminHeaders });
          }
          const extraUpdates = [];
          if (overwriteGroup) extraUpdates.push("group_tag = excluded.group_tag");
          if (overwriteSort) extraUpdates.push("sort_order = excluded.sort_order");
          if (overwriteSel) extraUpdates.push("selected_for_release = excluded.selected_for_release");
          if (overwriteSafety) extraUpdates.push("safety_tier = excluded.safety_tier");
          const extraSql = extraUpdates.length > 0 ? ",\n                     " + extraUpdates.join(",\n                     ") : "";
          stmts.push(
            env.DB.prepare(
              `INSERT INTO pixel_catalog_items(item_id, name, category, group_tag, safety_tier, selected_for_release, sort_order, zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json, updated_at_utc)
               VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15)
               ON CONFLICT(item_id) DO UPDATE SET
                 name = excluded.name,
                 category = excluded.category${extraSql},
                 zh_cols = excluded.zh_cols,
                 zh_rows = excluded.zh_rows,
                 en_cols = excluded.en_cols,
                 en_rows = excluded.en_rows,
                 frame_count = excluded.frame_count,
                 duration_ms = excluded.duration_ms,
                 item_json = excluded.item_json,
                 updated_at_utc = excluded.updated_at_utc`
            ).bind(itemId, name, category, groupTag, safetyTier, selVal, sortOrder, zhCols, zhRows, enCols, enRows, frameCount, durationMs, itemJson, nowIso)
          );
        }
        await env.DB.batch(stmts);
        return new Response(JSON.stringify({ ok: true, upserted: stmts.length }), { status: 200, headers: adminHeaders });
      }

      if (request.method === "POST" && path === "/api/admin/pixel-catalog/build-pack") {
        let body = {};
        try { body = await request.json(); } catch {}
        const packId = typeof body.pack_id === "string" && /^[a-z0-9][a-z0-9-]{1,47}$/.test(body.pack_id.trim())
          ? body.pack_id.trim()
          : "selected-release-v1";
        const version = typeof body.version === "string" && /^[0-9]+\.[0-9]+\.[0-9]+$/.test(body.version.trim())
          ? body.version.trim()
          : "1.0.0";
        const title = typeof body.title === "string" && body.title.trim().length > 0
          ? body.title.trim().slice(0, 64)
          : "已勾選入版像素動畫包";
        const declaredLicense = typeof body.license === "string" ? body.license.trim() : "";
        if (!ALLOWED_PIXEL_PACK_LICENSES.has(declaredLicense)) {
          return new Response(
            JSON.stringify({
              ok: false,
              error: "invalid_or_missing_permissive_license",
              allowed_licenses: Array.from(ALLOWED_PIXEL_PACK_LICENSES),
            }),
            { status: 400, headers: adminHeaders }
          );
        }
        let requestedTiers;
        if (body.safety_tiers === undefined) {
          // AGENTS.md §4 fail-safe default: bundle ONLY safety_tier='safe' unless caller explicitly requests other tiers.
          requestedTiers = ["safe"];
        } else {
          if (!Array.isArray(body.safety_tiers) || body.safety_tiers.length === 0) {
            return new Response(JSON.stringify({ ok: false, error: "no_safety_tiers_selected" }), { status: 400, headers: adminHeaders });
          }
          const validated = [];
          for (const rawT of body.safety_tiers) {
            const parsedT = parseSafetyTierStrict(rawT);
            if (!parsedT) {
              return new Response(
                JSON.stringify({ ok: false, error: "invalid_safety_tier", allowed_tiers: ["safe", "warn", "risk"] }),
                { status: 400, headers: adminHeaders }
              );
            }
            if (!validated.includes(parsedT)) validated.push(parsedT);
          }
          requestedTiers = validated;
        }
        const onlySelected = body.only_selected === true;
        const placeholders = requestedTiers.map((_, idx) => `?${idx + 1}`).join(", ");
        const whereClause = onlySelected
          ? `selected_for_release = 1 AND safety_tier IN (${placeholders})`
          : `safety_tier IN (${placeholders})`;
        const rows = await env.DB.prepare(
          `SELECT item_json, safety_tier FROM pixel_catalog_items
            WHERE ${whereClause}
            ORDER BY sort_order ASC, item_id ASC
            LIMIT 200`
        ).bind(...requestedTiers).all();
        const items = [];
        const tierCounts = { safe: 0, warn: 0, risk: 0 };
        for (const r of rows.results || []) {
          try {
            items.push(JSON.parse(r.item_json));
            const t = parseSafetyTierStrict(r.safety_tier) || "unspecified";
            tierCounts[t] = (tierCounts[t] || 0) + 1;
          } catch {}
        }
        if (items.length === 0) {
          return new Response(JSON.stringify({ ok: false, error: "no_selected_items" }), { status: 400, headers: adminHeaders });
        }
        const pack = {
          schema: "kw-pixel-v1",
          pack_id: packId,
          version,
          title,
          description: `自維運後台像素動畫資料庫組裝（共 ${items.length} 款，皆含注音與英文雙寬度版本）。`,
          author: "Keyboard-Wander",
          license: declaredLicense,
          default_grid: { cols: 24, rows: 10 },
          items,
        };
        const compactJson = JSON.stringify(pack);
        const sizeBytes = new TextEncoder().encode(compactJson).length;
        return new Response(
          JSON.stringify({
            ok: true,
            item_count: items.length,
            tier_counts: tierCounts,
            safety_tiers: requestedTiers,
            size_bytes: sizeBytes,
            max_bytes: 1048576,
            over_limit: sizeBytes > 1048576,
            pack,
          }),
          { status: 200, headers: adminHeaders }
        );
      }

      const catalogItemMatch = path.match(/^\/api\/admin\/pixel-catalog\/([a-z0-9_]{1,48})$/);
      if (catalogItemMatch && request.method === "PATCH") {
        const itemId = catalogItemMatch[1];
        let body;
        try { body = await request.json(); } catch {
          return new Response(JSON.stringify({ ok: false, error: "invalid_json" }), { status: 400, headers: adminHeaders });
        }
        const existing = await env.DB.prepare(
          `SELECT item_id, name, category, group_tag, safety_tier, selected_for_release, sort_order,
                  zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json
             FROM pixel_catalog_items WHERE item_id = ?1`
        ).bind(itemId).first();
        if (!existing) {
          return new Response(JSON.stringify({ ok: false, error: "not_found" }), { status: 404, headers: adminHeaders });
        }
        const sel = body.selected_for_release !== undefined
          ? (body.selected_for_release ? 1 : 0)
          : Number(existing.selected_for_release || 0);
        let safetyTier = normalizeSafetyTier(existing.safety_tier);
        if (body.safety_tier !== undefined) {
          const parsedTier = parseSafetyTierStrict(body.safety_tier);
          if (!parsedTier) {
            return new Response(
              JSON.stringify({ ok: false, error: "invalid_safety_tier", allowed_tiers: ["safe", "warn", "risk"] }),
              { status: 400, headers: adminHeaders }
            );
          }
          safetyTier = parsedTier;
        }
        const sortOrder = Number.isInteger(body.sort_order) ? body.sort_order : Number(existing.sort_order || 100);
        const groupTag = typeof body.group_tag === "string" && body.group_tag.trim()
          ? body.group_tag.trim().slice(0, 32)
          : String(existing.group_tag || "custom");
        let name = String(existing.name);
        let category = String(existing.category);
        let zhCols = Number(existing.zh_cols);
        let zhRows = Number(existing.zh_rows);
        let enCols = Number(existing.en_cols);
        let enRows = Number(existing.en_rows);
        let frameCount = Number(existing.frame_count);
        let durationMs = Number(existing.duration_ms);
        let itemJson = String(existing.item_json);
        if (body.item && typeof body.item === "object") {
          const it = body.item;
          if (typeof it.name === "string" && it.name.trim()) name = it.name.trim().slice(0, 48);
          if (typeof it.category === "string" && it.category.trim()) category = it.category.trim().slice(0, 24);
          zhCols = Number(it.cols || zhCols);
          zhRows = Number(it.rows || zhRows);
          enCols = Number(it.en_variant?.cols || 0);
          enRows = Number(it.en_variant?.rows || 0);
          frameCount = Array.isArray(it.frames) ? it.frames.length : frameCount;
          durationMs = Number(it.duration_ms || durationMs);
          itemJson = JSON.stringify(it);
          if (itemJson.length > 65536) {
            return new Response(JSON.stringify({ ok: false, error: "item_too_large" }), { status: 413, headers: adminHeaders });
          }
        }
        const nowIso = new Date().toISOString();
        await env.DB.prepare(
          `UPDATE pixel_catalog_items
              SET name = ?1, category = ?2, group_tag = ?3, safety_tier = ?4, selected_for_release = ?5, sort_order = ?6,
                  zh_cols = ?7, zh_rows = ?8, en_cols = ?9, en_rows = ?10, frame_count = ?11,
                  duration_ms = ?12, item_json = ?13, updated_at_utc = ?14
            WHERE item_id = ?15`
        ).bind(name, category, groupTag, safetyTier, sel, sortOrder, zhCols, zhRows, enCols, enRows, frameCount, durationMs, itemJson, nowIso, itemId).run();
        return new Response(
          JSON.stringify({ ok: true, item_id: itemId, safety_tier: safetyTier, selected_for_release: sel === 1, updated_at_utc: nowIso }),
          { status: 200, headers: adminHeaders }
        );
      }

      if (catalogItemMatch && request.method === "DELETE") {
        const itemId = catalogItemMatch[1];
        await env.DB.prepare("DELETE FROM pixel_catalog_items WHERE item_id = ?1").bind(itemId).run();
        return new Response(JSON.stringify({ ok: true, deleted: itemId }), { status: 200, headers: adminHeaders });
      }

      // 5d. Publish offline-signed Ed25519 + ML-DSA-65 manifest envelope directly to R2
      if (request.method === "PUT" && path === "/api/admin/manifest") {
        if (!env.PACKS_BUCKET) {
          return new Response(JSON.stringify({ error: "r2_not_bound" }), { status: 500, headers: adminHeaders });
        }
        const raw = await request.text();
        if (raw.length > 512 * 1024) {
          return new Response(JSON.stringify({ error: "manifest_too_large" }), { status: 413, headers: adminHeaders });
        }
        let envJson;
        try {
          envJson = JSON.parse(raw);
        } catch {
          return new Response(JSON.stringify({ error: "invalid_json" }), { status: 400, headers: adminHeaders });
        }
        if (
          typeof envJson.payload_b64 !== "string" || envJson.payload_b64.length < 16 ||
          typeof envJson.signature_ed25519 !== "string" || envJson.signature_ed25519.length < 64 ||
          typeof envJson.signature_mldsa65 !== "string" || envJson.signature_mldsa65.length < 1024
        ) {
          return new Response(
            JSON.stringify({ error: "missing_hybrid_envelope_fields (expected payload_b64, signature_ed25519, signature_mldsa65)" }),
            { status: 400, headers: adminHeaders }
          );
        }
        await env.PACKS_BUCKET.put("manifest.json", raw, {
          httpMetadata: { contentType: "application/json; charset=utf-8" },
        });
        return new Response(JSON.stringify({ ok: true, bytes: raw.length }), {
          status: 200,
          headers: adminHeaders,
        });
      }

      return new Response(JSON.stringify({ error: "not_found" }), { status: 404, headers: adminHeaders });
    }

    // 6. Clean static website routing for keyboardwander.kiliancraft.com (including 19 localized routes)
    if (env.ASSETS) {
      if (path === "/" || path === "/index.html") {
        return withLocaleHeaders(await env.ASSETS.fetch(request), "zh-Hant");
      }
      if (path === "/privacy" || path === "/privacy/") {
        return withLocaleHeaders(await env.ASSETS.fetch(new Request(new URL("/privacy", url.origin), request)), "zh-Hant");
      }
      if (path === "/terms" || path === "/terms/") {
        return withLocaleHeaders(await env.ASSETS.fetch(new Request(new URL("/terms", url.origin), request)), "zh-Hant");
      }
      const bareLocaleMatch = path.match(/^\/([a-z]{2,3}(?:-[a-z]{2})?)$/i);
      if (bareLocaleMatch) {
        const slug = bareLocaleMatch[1].toLowerCase();
        if (Object.prototype.hasOwnProperty.call(WEB_LOCALE_BCP47, slug)) {
          return withSiteSecurityHeaders(
            new Response(null, {
              status: 301,
              headers: { location: `/${slug}/${url.search}` },
            }),
          );
        }
      }
      const localeHomeMatch = path.match(/^\/([a-z]{2,3}(?:-[a-z]{2})?)\/$/i);
      if (localeHomeMatch) {
        const slug = localeHomeMatch[1].toLowerCase();
        if (Object.prototype.hasOwnProperty.call(WEB_LOCALE_BCP47, slug)) {
          // Fetch canonical "/" (not "/index.html") so Cloudflare Static Assets auto-trailing-slash never emits 307 -> "/".
          const publicOrigin = env.PUBLIC_DOMAIN ? `https://${env.PUBLIC_DOMAIN}` : url.origin;
          return withLocalizedSeoResponse(
            await env.ASSETS.fetch(new Request(new URL("/", url.origin), request)),
            env,
            url.origin,
            slug,
            WEB_LOCALE_BCP47[slug],
            "index",
            `${publicOrigin}/${slug}/`,
          );
        }
      }
      const localePageMatch = path.match(/^\/([a-z]{2,3}(?:-[a-z]{2})?)\/(privacy|terms)\/?$/i);
      if (localePageMatch) {
        const slug = localePageMatch[1].toLowerCase();
        const page = localePageMatch[2].toLowerCase();
        if (Object.prototype.hasOwnProperty.call(WEB_LOCALE_BCP47, slug)) {
          // Fetch canonical "/privacy" or "/terms" (not "*.html") so Static Assets serves 200 directly instead of 307.
          const publicOrigin = env.PUBLIC_DOMAIN ? `https://${env.PUBLIC_DOMAIN}` : url.origin;
          return withLocalizedSeoResponse(
            await env.ASSETS.fetch(new Request(new URL(`/${page}`, url.origin), request)),
            env,
            url.origin,
            slug,
            WEB_LOCALE_BCP47[slug],
            page,
            `${publicOrigin}/${slug}/${page}`,
          );
        }
      }
      return withSiteSecurityHeaders(await env.ASSETS.fetch(request));
    }

    return new Response("Not Found", { status: 404 });
  },
};
