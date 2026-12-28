import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { blake3Hex512 } from "../src/blake3.js";
import worker from "../src/worker.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test("BLAKE3-512 matches official third_party/BLAKE3 test_vectors.json across all vector lengths", () => {
  const vecPath = path.resolve(__dirname, "../../third_party/BLAKE3/test_vectors/test_vectors.json");
  const vectors = JSON.parse(fs.readFileSync(vecPath, "utf8"));
  for (const c of vectors.cases) {
    if (c.input_len > 102400) continue;
    const input = new Uint8Array(c.input_len);
    for (let i = 0; i < input.length; i++) input[i] = i % 251;
    const actual512 = blake3Hex512(input);
    assert.equal(
      actual512,
      c.hash.slice(0, 128),
      `BLAKE3-512 mismatch for input_len=${c.input_len}`,
    );
  }
});

test("Website static asset responses include strict CSP (no Ko-fi), HSTS, and Permissions-Policy", async () => {
  const env = {
    ASSETS: {
      fetch: async () => new Response("<html>ok</html>", { status: 200, headers: { "content-type": "text/html" } }),
    },
  };
  const res = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/"), env, {});
  assert.equal(res.status, 200);
  const csp = res.headers.get("content-security-policy") || "";
  assert.ok(!csp.includes("ko-fi.com"), `CSP must not allow ko-fi.com: ${csp}`);
  assert.ok(csp.includes("challenges.cloudflare.com"));
  assert.ok((res.headers.get("strict-transport-security") || "").includes("max-age=31536000"));
  assert.ok((res.headers.get("permissions-policy") || "").includes("camera=()"));
});

test("POST /api/web-metric enforces strict event key allowlist", async () => {
  const executed = [];
  const env = {
    DB: {
      prepare: (sql) => ({
        bind: (...args) => ({ sql, args }),
      }),
      batch: async (stmts) => {
        executed.push(...stmts);
      },
    },
  };
  const req = new Request("https://keyboardwander.kiliancraft.com/api/web-metric", {
    method: "POST",
    headers: { "content-type": "application/json", "cf-connecting-ip": "203.0.113.10" },
    body: JSON.stringify({
      events: [
        { k: "kofi_click", c: 2 },
        { k: "shot_open_3", c: 1 },
        { k: "arbitrary_attacker_key_12345", c: 9 },
        { k: "shot_open_999", c: 5 },
      ],
    }),
  });
  const res = await worker.fetch(req, env, {});
  assert.equal(res.status, 204);
  const keys = executed.map((s) => s.args[1]);
  assert.deepEqual(keys, ["kofi_click", "shot_open_3"]);
});

test("iOS wishlist PoW rejects replay of a solved token", async () => {
  const inserted = [];
  const env = {
    POW_HMAC_SECRET: "unit-test-dedicated-pow-secret-32bytes!",
    DB: {
      prepare: (sql) => ({
        bind: (...args) => ({
          first: async () => (sql.includes("COUNT(*)") ? { cnt: inserted.length } : null),
          run: async () => {
            inserted.push(args[1]);
            return { success: true };
          },
        }),
        first: async () => ({ cnt: inserted.length }),
      }),
    },
  };

  // 1. Fetch PoW challenge
  const getRes = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/api/ios-wishlist"), env, {});
  assert.equal(getRes.status, 200);
  const { challenge } = await getRes.json();
  assert.ok(challenge && challenge.token);

  // 2. Solve PoW
  let solution = -1;
  const enc = new TextEncoder();
  for (let n = 0; n <= challenge.max; n++) {
    const buf = await crypto.subtle.digest("SHA-256", enc.encode(`${challenge.salt}:${n}`));
    const hex = Array.from(new Uint8Array(buf)).map((b) => b.toString(16).padStart(2, "0")).join("");
    if (hex === challenge.challenge) {
      solution = n;
      break;
    }
  }
  assert.ok(solution >= 0, "Expected valid PoW solution");

  // 3. First submission succeeds
  const post1 = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/ios-wishlist", {
      method: "POST",
      headers: { "content-type": "application/json", "cf-connecting-ip": "203.0.113.11" },
      body: JSON.stringify({ contact_label: "alice", pow_token: challenge.token, pow_number: solution }),
    }),
    env,
    {},
  );
  assert.equal(post1.status, 201);

  // 4. Replaying the exact same PoW token must be rejected
  const post2 = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/ios-wishlist", {
      method: "POST",
      headers: { "content-type": "application/json", "cf-connecting-ip": "203.0.113.11" },
      body: JSON.stringify({ contact_label: "bob", pow_token: challenge.token, pow_number: solution }),
    }),
    env,
    {},
  );
  assert.equal(post2.status, 400);
});

test("POST /api/admin/pixel-pack rejects missing/non-permissive license and emits blake3_512 + sha512", async () => {
  const r2Store = new Map();
  const env = {
    ADMIN_API_TOKEN: "test-admin-token-0123456789abcdef",
    PACKS_BUCKET: {
      head: async (k) => r2Store.get(k) || null,
      get: async (k) => {
        const v = r2Store.get(k);
        return v ? { json: async () => JSON.parse(v.body) } : null;
      },
      put: async (k, body, opts) => {
        r2Store.set(k, { body, customMetadata: opts?.customMetadata || {} });
        return { key: k };
      },
    },
  };

  const basePack = {
    schema: "kw-pixel-v1",
    pack_id: "demo-pack",
    version: "1.0.0",
    title: "Demo Pack",
    items: [
      {
        id: "dot",
        name: "Dot",
        triggers: ["hi"],
        cols: 3,
        rows: 3,
        frames: [["...", ".#.", "..."]],
      },
    ],
  };

  // Missing license must fail 400 (no silent MIT fabrication)
  const badRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: JSON.stringify(basePack),
    }),
    env,
    {},
  );
  assert.equal(badRes.status, 400);

  // Explicit MIT license succeeds and emits both sha512 and blake3_512
  const okPack = { ...basePack, license: "MIT" };
  const okRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: JSON.stringify(okPack),
    }),
    env,
    {},
  );
  assert.equal(okRes.status, 200);
  const body = await okRes.json();
  assert.equal(body.ok, true);
  assert.match(body.manifest_entry.sha512, /^[0-9a-f]{128}$/);
  assert.match(body.manifest_entry.blake3_512, /^[0-9a-f]{128}$/);
  assert.equal(body.manifest_entry.license, "MIT");
});
