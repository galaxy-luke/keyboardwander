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

test("safe-v1.kwpixel.json passes strict POST /api/admin/pixel-pack schema & contains zero warn/risk items", async () => {
  const packPath = path.resolve(__dirname, "../../shared/pixel-board/packs/safe-v1.kwpixel.json");
  const raw = fs.readFileSync(packPath, "utf8");
  const parsed = JSON.parse(raw);
  assert.equal(parsed.pack_id, "safe-v1");
  assert.equal(parsed.items.length, 40);
  const forbidden = new Set([
    "lich_helm", "frostmourne", "azure_eyes",
    "nvidia_logo", "amd_logo", "gemini_logo", "claude_logo", "chatgpt_logo", "tsmc_logo",
    "btc_logo", "eth_logo", "ada_logo", "zelda_triforce",
  ]);
  for (const it of parsed.items) {
    assert.ok(!forbidden.has(it.id), `Forbidden warn/risk item leaked into safe-v1: ${it.id}`);
  }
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
  const res = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: raw,
    }),
    env,
    {},
  );
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.manifest_entry.pack_id, "safe-v1");
  assert.equal(body.manifest_entry.license, "MIT");
  assert.match(body.manifest_entry.sha512, /^[0-9a-f]{128}$/);
  assert.match(body.manifest_entry.blake3_512, /^[0-9a-f]{128}$/);
});

test("hero-pop-v1.kwpixel.json passes strict POST /api/admin/pixel-pack schema & dual-hash validation", async () => {
  const packPath = path.resolve(__dirname, "../public/packs/hero-pop-v1.kwpixel.json");
  if (!fs.existsSync(packPath)) return;
  const raw = fs.readFileSync(packPath, "utf8");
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
  const res = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: raw,
    }),
    env,
    {},
  );
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.manifest_entry.pack_id, "hero-pop-v1");
  assert.match(body.manifest_entry.sha512, /^[0-9a-f]{128}$/);
  assert.match(body.manifest_entry.blake3_512, /^[0-9a-f]{128}$/);
});

test("catalog-default-v1.kwpixel.json passes strict POST /api/admin/pixel-pack schema with all 52 dual-width items", async () => {
  const packPath = path.resolve(__dirname, "../public/packs/catalog-default-v1.kwpixel.json");
  if (!fs.existsSync(packPath)) return;
  const raw = fs.readFileSync(packPath, "utf8");
  const parsed = JSON.parse(raw);
  assert.equal(parsed.items.length, 52);
  for (const it of parsed.items) {
    assert.ok(it.en_variant && Array.isArray(it.en_variant.frames), `Missing en_variant on ${it.id}`);
    assert.ok(it.frames.length >= 6 && it.frames.length <= 16, `Expected 6..16 zh frames on ${it.id}`);
    assert.equal(it.en_variant.frames.length, it.frames.length, `Matched frame count on ${it.id}`);
  }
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
  const res = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: raw,
    }),
    env,
    {},
  );
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.manifest_entry.pack_id, "catalog-default-v1");
  assert.equal(body.manifest_entry.license, "MIT");
  assert.ok(body.manifest_entry.size_bytes > 0 && body.manifest_entry.size_bytes <= 1048576);
  assert.match(body.manifest_entry.sha512, /^[0-9a-f]{128}$/);
  assert.match(body.manifest_entry.blake3_512, /^[0-9a-f]{128}$/);
});

test("Pixel Catalog D1 Admin API supports safety_tier (safe/warn/risk), bulk-upsert, GET, PATCH, tier build-pack, and DELETE", async () => {
  const rows = new Map();
  const makeMockDb = () => ({
    prepare: (sql) => {
      const exec = (args = []) => ({
        all: async () => {
          let list = Array.from(rows.values());
          if (sql.includes("selected_for_release = 1")) {
            list = list.filter((r) => r.selected_for_release === 1);
          }
          if (sql.includes("safety_tier IN")) {
            const allowed = new Set(args);
            list = list.filter((r) => allowed.has(r.safety_tier));
          }
          list.sort((a, b) => a.sort_order - b.sort_order || a.item_id.localeCompare(b.item_id));
          return { results: list };
        },
        first: async () => {
          if (sql.includes("WHERE item_id = ?1")) {
            return rows.get(args[0]) || null;
          }
          return null;
        },
        run: async () => {
          if (sql.startsWith("INSERT INTO pixel_catalog_items")) {
            const [
              item_id, name, category, group_tag, safety_tier, selected_for_release, sort_order,
              zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json, updated_at_utc,
            ] = args;
            const prev = rows.get(item_id);
            const keepSel = !sql.includes("selected_for_release = excluded.selected_for_release");
            const keepSafety = !sql.includes("safety_tier = excluded.safety_tier");
            rows.set(item_id, {
              item_id, name, category, group_tag,
              safety_tier: prev && keepSafety ? prev.safety_tier : safety_tier,
              selected_for_release: prev && keepSel ? prev.selected_for_release : selected_for_release,
              sort_order, zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json, updated_at_utc,
            });
          } else if (sql.startsWith("UPDATE pixel_catalog_items")) {
            const [
              name, category, group_tag, safety_tier, selected_for_release, sort_order,
              zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json, updated_at_utc, item_id,
            ] = args;
            if (rows.has(item_id)) {
              rows.set(item_id, {
                item_id, name, category, group_tag, safety_tier, selected_for_release, sort_order,
                zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json, updated_at_utc,
              });
            }
          } else if (sql.startsWith("DELETE FROM pixel_catalog_items")) {
            rows.delete(args[0]);
          }
          return { success: true };
        },
      });
      return {
        ...exec([]),
        bind: (...args) => exec(args),
      };
    },
    batch: async (stmts) => {
      for (const s of stmts) await s.run();
      return [];
    },
  });

  const env = {
    ADMIN_API_TOKEN: "test-admin-token-0123456789abcdef",
    DB: makeMockDb(),
  };
  const authHeaders = {
    authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
    "content-type": "application/json",
  };

  // 1. Bulk upsert 2 items (safe + risk)
  const upRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/bulk-upsert", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({
        items: [
          {
            group_tag: "萌寵鳥類",
            safety_tier: "safe",
            sort_order: 10,
            selected_for_release: false,
            item: {
              id: "running_pony",
              name: "小馬奔跑",
              category: "pet",
              triggers: ["小馬"],
              cols: 4,
              rows: 3,
              duration_ms: 4800,
              frames: [["....", ".##.", "...."]],
              en_variant: { cols: 6, rows: 3, frames: [["......", "..##..", "......"]] },
            },
          },
          {
            group_tag: "科技加密",
            safety_tier: "risk",
            sort_order: 20,
            selected_for_release: true,
            item: {
              id: "nvidia_logo",
              name: "NVIDIA",
              category: "custom",
              triggers: ["nvidia"],
              cols: 4,
              rows: 3,
              duration_ms: 4800,
              frames: [["....", ".##.", "...."]],
              en_variant: { cols: 6, rows: 3, frames: [["......", "..##..", "......"]] },
            },
          },
        ],
      }),
    }),
    env,
    {},
  );
  assert.equal(upRes.status, 200);
  const upBody = await upRes.json();
  assert.equal(upBody.upserted, 2);

  // 2. PATCH nvidia_logo safety_tier -> "warn", running_pony selected -> true
  const patchTier = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/nvidia_logo", {
      method: "PATCH",
      headers: authHeaders,
      body: JSON.stringify({ safety_tier: "warn" }),
    }),
    env,
    {},
  );
  assert.equal(patchTier.status, 200);
  assert.equal((await patchTier.json()).safety_tier, "warn");

  const patchSel = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/running_pony", {
      method: "PATCH",
      headers: authHeaders,
      body: JSON.stringify({ selected_for_release: true }),
    }),
    env,
    {},
  );
  assert.equal(patchSel.status, 200);

  // 3. build-pack filtered strictly by safety_tiers: ["safe"] returns ONLY running_pony
  const safeBuild = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ pack_id: "safe-only", version: "1.0.0", safety_tiers: ["safe"] }),
    }),
    env,
    {},
  );
  assert.equal(safeBuild.status, 200);
  const safeBody = await safeBuild.json();
  assert.equal(safeBody.item_count, 1);
  assert.equal(safeBody.pack.items[0].id, "running_pony");
  assert.deepEqual(safeBody.tier_counts, { safe: 1, warn: 0, risk: 0 });

  // 4. build-pack with ["safe", "warn"] returns both
  const bothBuild = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ pack_id: "safe-warn", version: "1.0.0", safety_tiers: ["safe", "warn"] }),
    }),
    env,
    {},
  );
  assert.equal(bothBuild.status, 200);
  assert.equal((await bothBuild.json()).item_count, 2);

  // 5. DELETE nvidia_logo
  const delRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/nvidia_logo", {
      method: "DELETE",
      headers: { authorization: authHeaders.authorization },
    }),
    env,
    {},
  );
  assert.equal(delRes.status, 200);
  assert.equal(rows.size, 1);
});
