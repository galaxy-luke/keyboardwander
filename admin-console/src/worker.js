/**
 * FongKey Zero-PII Serverless Operations Worker (Cloudflare Workers + D1 + R2)
 *
 * Privacy Constitution:
 *  - NEVER logs or stores client IP addresses, User-Agent strings, cookies, or device IDs.
 *  - Download analytics increment ONLY (pack_id, version, day_utc) counters.
 *  - Debug ticket endpoint enforces strict schema & size limits and strips any unknown fields.
 */

const JSON_HEADERS = {
  "content-type": "application/json; charset=utf-8",
  "cache-control": "no-store",
  "x-content-type-options": "nosniff",
};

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
        },
      });
    }

    // 2. Public R2 mirror download with anonymous daily +1 counter (0 IP / 0 UA)
    if (request.method === "GET" && path.startsWith("/packs/")) {
      const key = path.slice("/packs/".length);
      if (!key || key.includes("..")) {
        return new Response("Invalid key", { status: 400 });
      }
      const obj = env.PACKS_BUCKET ? await env.PACKS_BUCKET.get(key) : null;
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
        },
      });
    }

    // 3. Opt-in user-inspected Zero-PII debug report submission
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
      if (data.report_schema !== "fongkey-zero-pii-v1") {
        return new Response(JSON.stringify({ error: "unsupported_schema" }), {
          status: 400,
          headers: JSON_HEADERS,
        });
      }
      // Whitelist strictly non-PII numeric metrics (prevent arbitrary JSON injection)
      const rawMetrics = (data.ime_numeric_metrics && typeof data.ime_numeric_metrics === "object")
        ? data.ime_numeric_metrics
        : {};
      const allowedMetricKeys = [
        "abi", "cold_start_us", "keystrokes", "p50_us", "p95_us", "p99_us",
        "mapped_bytes", "arena_peak", "opencc_loaded", "armor_active", "user_db_mode", "errors",
      ];
      const cleanMetrics = {};
      for (const k of allowedMetricKeys) {
        if (typeof rawMetrics[k] === "number" && Number.isFinite(rawMetrics[k])) {
          cleanMetrics[k] = rawMetrics[k];
        }
      }
      const sanitized = {
        report_schema: "fongkey-zero-pii-v1",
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
          `INSERT INTO debug_tickets(created_at_utc, app_version, android_sdk, device_model, payload_json)
           VALUES (?1, ?2, ?3, ?4, ?5)`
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

    // 4. Maintainer-only anonymous analytics & ticket listing
    if (request.method === "GET" && path === "/api/admin/overview") {
      if (!(await isAdminAuthorized(request, env))) {
        return new Response(JSON.stringify({ error: "unauthorized" }), {
          status: 401,
          headers: JSON_HEADERS,
        });
      }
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
            `SELECT id, created_at_utc, app_version, android_sdk, device_model, payload_json
             FROM debug_tickets ORDER BY id DESC LIMIT 30`
          ).all()).results
        : [];
      return new Response(JSON.stringify({ downloads, tickets }), {
        status: 200,
        headers: JSON_HEADERS,
      });
    }

    return new Response("Not Found", { status: 404 });
  },
};
