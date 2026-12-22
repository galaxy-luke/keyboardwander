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

const JSON_HEADERS = {
  "content-type": "application/json; charset=utf-8",
  "cache-control": "no-store",
  "x-content-type-options": "nosniff",
  "x-frame-options": "DENY",
  "referrer-policy": "no-referrer",
};

const WEBSITE_CSP =
  "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' https://storage.ko-fi.com; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

function withSiteSecurityHeaders(assetRes) {
  const headers = new Headers(assetRes.headers);
  if (headers.get("content-type") === "text/plain") {
    headers.set("content-type", "text/plain; charset=utf-8");
  }
  headers.set("content-security-policy", WEBSITE_CSP);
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

function adminCorsHeaders(request, env) {
  const origin = request.headers.get("origin") || "";
  const allowed = new Set([
    env.ADMIN_DOMAIN ? `https://${env.ADMIN_DOMAIN}` : "",
    "https://keyboardwander-admin.pages.dev",
  ]);
  const headers = { ...JSON_HEADERS, vary: "Origin" };
  if (origin && allowed.has(origin)) {
    headers["access-control-allow-origin"] = origin;
    headers["access-control-allow-methods"] = "GET, PUT, PATCH, OPTIONS";
    headers["access-control-allow-headers"] = "authorization, content-type";
    headers["access-control-max-age"] = "86400";
  }
  return headers;
}

const ALLOWED_CONTACT_CATEGORIES = new Set(["bug", "feature", "security", "sponsor", "other"]);
const ALLOWED_CONTACT_STATUSES = new Set(["new", "replied", "archived"]);
const ALLOWED_TICKET_STATUSES = new Set(["open", "resolved"]);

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

export default {
  async fetch(request, env) {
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
        const version = parts.length >= 2 ? parts[0].slice(0, 32) : "latest";
        const packId = (parts[parts.length - 1] || "unknown").slice(0, 96);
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

    // 3. Public Contact Us Form (POST /api/contact -> D1 contact_messages, 0 IP stored)
    if (request.method === "POST" && path === "/api/contact") {
      const allowed = await checkEphemeralRateLimit(request, 5);
      if (!allowed) {
        return new Response(JSON.stringify({ ok: false, error: "送出過於頻繁，請稍後再試" }), {
          status: 429,
          headers: JSON_HEADERS,
        });
      }
      const raw = await request.text();
      if (raw.length > 8192) {
        return new Response(JSON.stringify({ ok: false, error: "訊息長度超過上限 (8 KB)" }), {
          status: 413,
          headers: JSON_HEADERS,
        });
      }
      let data;
      try {
        data = JSON.parse(raw);
      } catch {
        return new Response(JSON.stringify({ ok: false, error: "invalid_json" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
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
      if (env.DB) {
        const res = await env.DB.prepare(
          `INSERT INTO contact_messages(created_at_utc, category, sender_name, reply_email, message, status, admin_note)
           VALUES (?1, ?2, ?3, ?4, ?5, 'new', '')`
        )
          .bind(new Date().toISOString(), category, senderName, replyEmail, message)
          .run();
        insertedId = res?.meta?.last_row_id ?? null;
      }
      return new Response(JSON.stringify({ ok: true, id: insertedId }), {
        status: 201,
        headers: JSON_HEADERS,
      });
    }

    // 4. Opt-in user-inspected Zero-PII debug report submission
    if (request.method === "POST" && path === "/api/debug-report") {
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
      const sanitized = {
        report_schema: "keyboardwander-zero-pii-v1",
        app_version: String(data.app_version || "unknown").slice(0, 48),
        app_version_code: Number(data.app_version_code || 0),
        android_sdk: Number(data.android_sdk || 0),
        device_manufacturer: String(data.device_manufacturer || "").slice(0, 48),
        device_model: String(data.device_model || "").slice(0, 64),
        supported_abis: String(data.supported_abis || "").slice(0, 64),
        whisper_installed: Boolean(data.whisper_installed),
        zipformer_installed: Boolean(data.zipformer_installed),
        vault_mounted: Boolean(data.vault_mounted),
        vault_hw_tier: String(data.vault_hw_tier || "").slice(0, 32),
        ime_numeric_metrics: cleanMetrics,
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

      // 5a. Unified overview (contacts + downloads + tickets)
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
               FROM debug_tickets ORDER BY id DESC LIMIT 40`
            ).all()).results
          : [];
        const contacts = env.DB
          ? (await env.DB.prepare(
              `SELECT id, created_at_utc, category, sender_name, reply_email, message, status, admin_note
               FROM contact_messages ORDER BY id DESC LIMIT 60`
            ).all()).results
          : [];
        return new Response(JSON.stringify({ downloads, tickets, contacts }), {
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

    // 6. Clean static website routing for keyboardwander.kiliancraft.com (/privacy -> /privacy.html, /terms -> /terms.html)
    if (env.ASSETS) {
      if (path === "/privacy") {
        return withSiteSecurityHeaders(await env.ASSETS.fetch(new Request(new URL("/privacy.html", url.origin), request)));
      }
      if (path === "/terms") {
        return withSiteSecurityHeaders(await env.ASSETS.fetch(new Request(new URL("/terms.html", url.origin), request)));
      }
      return withSiteSecurityHeaders(await env.ASSETS.fetch(request));
    }

    return new Response("Not Found", { status: 404 });
  },
};
