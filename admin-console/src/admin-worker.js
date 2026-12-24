/**
 * Keyboard-Wander Zero-Trust Admin Console Gateway (keyboardwander-admin.kiliancraft.com)
 *
 * Security model:
 *  - Edge protected by Cloudflare Zero Trust Access (Google / One-time PIN SSO).
 *  - Every request cryptographically verifies the RS256 Cf-Access-Jwt-Assertion JWT against
 *    the team's JWKS certs + pinned ACCESS_AUD before proxying via Worker Service Binding
 *    (env.OPS_WORKER) with server-side Bearer ADMIN_API_TOKEN.
 *  - Zero tokens or passwords are ever entered or stored in the browser!
 */

const SECURE_JSON_HEADERS = {
  "content-type": "application/json; charset=utf-8",
  "cache-control": "no-store",
  "x-content-type-options": "nosniff",
  "x-frame-options": "DENY",
  "referrer-policy": "no-referrer",
};

let jwksCache = { fetchedAt: 0, keysByKid: new Map() };

function base64UrlToUint8Array(b64url) {
  const pad = "=".repeat((4 - (b64url.length % 4)) % 4);
  const b64 = (b64url + pad).replace(/-/g, "+").replace(/_/g, "/");
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function decodeJwtPart(b64url) {
  const bytes = base64UrlToUint8Array(b64url);
  return JSON.parse(new TextDecoder().decode(bytes));
}

function extractAccessJwt(request) {
  const hdr = request.headers.get("cf-access-jwt-assertion");
  if (hdr && hdr.trim()) return hdr.trim();
  const cookie = request.headers.get("cookie") || "";
  for (const part of cookie.split(";")) {
    const [k, ...rest] = part.trim().split("=");
    if (k === "CF_Authorization") {
      return decodeURIComponent(rest.join("="));
    }
  }
  return "";
}

async function getAccessPublicKey(teamDomain, kid, forceRefresh = false) {
  const now = Date.now();
  if (!forceRefresh && now - jwksCache.fetchedAt < 10 * 60 * 1000 && jwksCache.keysByKid.has(kid)) {
    return jwksCache.keysByKid.get(kid);
  }
  const resp = await fetch(`https://${teamDomain}/cdn-cgi/access/certs`, {
    cf: { cacheTtl: 300, cacheEverything: true },
  });
  if (!resp.ok) throw new Error(`JWKS fetch failed (${resp.status})`);
  const data = await resp.json();
  const map = new Map();
  for (const jwk of data.keys || []) {
    if (jwk.kty === "RSA" && jwk.kid) {
      const cryptoKey = await crypto.subtle.importKey(
        "jwk",
        jwk,
        { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
        false,
        ["verify"],
      );
      map.set(jwk.kid, cryptoKey);
    }
  }
  jwksCache = { fetchedAt: now, keysByKid: map };
  return map.get(kid) || null;
}

async function verifyAccessJwt(request, env) {
  const teamDomain = env.ACCESS_TEAM_DOMAIN;
  const expectedAud = env.ACCESS_AUD;
  if (!teamDomain || !expectedAud) return null;

  const jwt = extractAccessJwt(request);
  if (!jwt) return null;
  const parts = jwt.split(".");
  if (parts.length !== 3) return null;

  let header, payload;
  try {
    header = decodeJwtPart(parts[0]);
    payload = decodeJwtPart(parts[1]);
  } catch {
    return null;
  }
  if (header.alg !== "RS256" || !header.kid) return null;

  let pubKey = await getAccessPublicKey(teamDomain, header.kid, false);
  if (!pubKey) {
    pubKey = await getAccessPublicKey(teamDomain, header.kid, true);
  }
  if (!pubKey) return null;

  const sigBytes = base64UrlToUint8Array(parts[2]);
  const signingInput = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const validSig = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", pubKey, sigBytes, signingInput);
  if (!validSig) return null;

  const nowSec = Math.floor(Date.now() / 1000);
  if (payload.iss !== `https://${teamDomain}`) return null;
  const auds = Array.isArray(payload.aud) ? payload.aud : [payload.aud];
  if (!auds.includes(expectedAud)) return null;
  if (typeof payload.exp !== "number" || nowSec >= payload.exp) return null;
  if (typeof payload.nbf === "number" && nowSec < payload.nbf - 60) return null;

  return {
    email: String(payload.email || ""),
    sub: String(payload.sub || ""),
  };
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;

    // Require valid Cloudflare Zero Trust Access JWT for all requests
    const identity = await verifyAccessJwt(request, env);
    if (!identity) {
      return new Response(
        JSON.stringify({
          error: "zero_trust_jwt_required",
          hint: "請透過 Cloudflare Zero Trust Access 登入後存取管理後台",
        }),
        { status: 401, headers: SECURE_JSON_HEADERS },
      );
    }

    // Current SSO identity badge
    if (request.method === "GET" && path === "/api/admin/session") {
      return new Response(JSON.stringify({ ok: true, email: identity.email }), {
        status: 200,
        headers: SECURE_JSON_HEADERS,
      });
    }

    // Same-origin proxy to keyboardwander-ops-worker over Service Binding (zero client token needed)
    if (path.startsWith("/api/admin/")) {
      if (!env.OPS_WORKER || !env.ADMIN_API_TOKEN) {
        return new Response(JSON.stringify({ error: "admin_gateway_not_configured" }), {
          status: 500,
          headers: SECURE_JSON_HEADERS,
        });
      }
      const fwdHeaders = new Headers(request.headers);
      fwdHeaders.set("authorization", `Bearer ${env.ADMIN_API_TOKEN}`);
      fwdHeaders.delete("cf-access-jwt-assertion");
      fwdHeaders.delete("cookie");

      const fwdReq = new Request(new URL(url.pathname + url.search, "https://internal.ops").toString(), {
        method: request.method,
        headers: fwdHeaders,
        body: request.method === "GET" || request.method === "HEAD" ? undefined : request.body,
      });
      return env.OPS_WORKER.fetch(fwdReq);
    }

    if (env.ASSETS) {
      const assetRes = await env.ASSETS.fetch(request);
      const headers = new Headers(assetRes.headers);
      headers.set("x-content-type-options", "nosniff");
      headers.set("x-frame-options", "DENY");
      headers.set("referrer-policy", "no-referrer");
      headers.set(
        "content-security-policy",
        "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"
      );
      const body = assetRes.status === 204 || assetRes.status === 304 ? null : assetRes.body;
      return new Response(body, {
        status: assetRes.status,
        statusText: assetRes.statusText,
        headers,
      });
    }
    return new Response("Not Found", { status: 404 });
  },
};
