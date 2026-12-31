import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { blake3Hex512 } from "../src/blake3.js";
import worker from "../src/worker.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

const SELF_CONTAINED_BLAKE3_512_VECTORS = [
  { len: 0, hash512: "af1349b9f5f9a1a6a0404dea36dcc9499bcb25c9adc112b7cc9a93cae41f3262e00f03e7b69af26b7faaf09fcd333050338ddfe085b8cc869ca98b206c08243a" },
  { len: 3, hash512: "e1be4d7a8ab5560aa4199eea339849ba8e293d55ca0a81006726d184519e647f5b49b82f805a538c68915c1ae8035c900fd1d4b13902920fd05e1450822f36de" },
  { len: 1024, hash512: "42214739f095a406f3fc83deb889744ac00df831c10daa55189b5d121c855af71cf8107265ecdaf8505b95d8fcec83a98a6a96ea5109d2c179c47a387ffbb404" },
  { len: 1025, hash512: "d00278ae47eb27b34faecf67b4fe263f82d5412916c1ffd97c8cb7fb814b8444f4c4a22b4b399155358a994e52bf255de60035742ec71bd08ac275a1b51cc6bf" },
  { len: 2048, hash512: "e776b6028c7cd22a4d0ba182a8bf62205d2ef576467e838ed6f2529b85fba24a9a60bf80001410ec9eea6698cd537939fad4749edd484cb541aced55cd9bf547" },
  { len: 3072, hash512: "b98cb0ff3623be03326b373de6b9095218513e64f1ee2edd2525c7ad1e5cffd29a3f6b0b978d6608335c09dc94ccf682f9951cdfc501bfe47b9c9189a6fc7b40" },
  { len: 4096, hash512: "015094013f57a5277b59d8475c0501042c0b642e531b0a1c8f58d2163229e9690289e9409ddb1b99768eafe1623da896faf7e1114bebeadc1be30829b6f8af70" },
];

test("BLAKE3-512 matches official test vectors across single- and multi-chunk lengths", () => {
  const vecPath = path.resolve(__dirname, "../../third_party/BLAKE3/test_vectors/test_vectors.json");
  const cases = fs.existsSync(vecPath)
    ? JSON.parse(fs.readFileSync(vecPath, "utf8")).cases.filter((c) => c.input_len <= 102400).map((c) => ({ len: c.input_len, hash512: c.hash.slice(0, 128) }))
    : SELF_CONTAINED_BLAKE3_512_VECTORS;
  for (const c of cases) {
    const input = new Uint8Array(c.len);
    for (let i = 0; i < input.length; i++) input[i] = i % 251;
    const actual512 = blake3Hex512(input);
    assert.equal(actual512, c.hash512, `BLAKE3-512 mismatch for input_len=${c.len}`);
  }
});

test("Website static asset responses include strict CSP (zero Ko-fi scripts or iframes), HSTS, and Permissions-Policy", async () => {
  const env = {
    ASSETS: {
      fetch: async () => new Response("<html>ok</html>", { status: 200, headers: { "content-type": "text/html" } }),
    },
  };
  const res = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/"), env, {});
  assert.equal(res.status, 200);
  const csp = res.headers.get("content-security-policy") || "";
  const directive = (name) => {
    const found = csp.split(";").map((s) => s.trim()).find((s) => s.startsWith(`${name} `));
    return found || "";
  };
  assert.ok(!csp.includes("ko-fi.com"), `CSP must never allow ko-fi.com scripts, images, or iframes: ${csp}`);
  assert.ok(directive("script-src").includes("https://challenges.cloudflare.com"));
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
  assert.equal(body.manifest_entry.safety_tier, "unspecified");

  // Explicit safety_tier="safe" must pass root-key allowlist and populate manifest_entry
  const safeRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: JSON.stringify({ ...okPack, pack_id: "demo-safe", safety_tier: "safe" }),
    }),
    env,
    {},
  );
  assert.equal(safeRes.status, 200);
  const safeBody = await safeRes.json();
  assert.equal(safeBody.manifest_entry.safety_tier, "safe");

  // Invalid safety_tier must fail 400
  const badTierRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: JSON.stringify({ ...okPack, pack_id: "demo-bad-tier", safety_tier: "unknown_tier" }),
    }),
    env,
    {},
  );
  assert.equal(badTierRes.status, 400);
  const badTierBody = await badTierRes.json();
  assert.equal(badTierBody.error, "invalid_safety_tier");

  // Unauthorized request must return 401
  const unauthRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(okPack),
    }),
    env,
    {},
  );
  assert.equal(unauthRes.status, 401);

  // Oversized payload (> 1 MiB) must return 413
  const oversizedRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-pack", {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.ADMIN_API_TOKEN}`,
        "content-type": "application/json",
      },
      body: " ".repeat(1048577),
    }),
    env,
    {},
  );
  assert.equal(oversizedRes.status, 413);
});

test("safe-v1.kwpixel.json passes strict POST /api/admin/pixel-pack schema & contains zero warn/risk items", async () => {
  const packPath = path.resolve(__dirname, "../../shared/pixel-board/packs/safe-v1.kwpixel.json");
  const raw = fs.readFileSync(packPath, "utf8");
  const parsed = JSON.parse(raw);
  assert.equal(parsed.pack_id, "safe-v1");
  assert.equal(parsed.items.length, 41);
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

test("hero-pop-v1.kwpixel.json passes strict POST /api/admin/pixel-pack schema & dual-hash validation", async (t) => {
  const packPath = path.resolve(__dirname, "../public/packs/hero-pop-v1.kwpixel.json");
  if (!fs.existsSync(packPath)) {
    t.skip("private local pack not present in fresh clone");
    return;
  }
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

test("catalog-default-v1.kwpixel.json passes strict POST /api/admin/pixel-pack schema with all 52 dual-width items", async (t) => {
  const packPath = path.resolve(__dirname, "../public/packs/catalog-default-v1.kwpixel.json");
  if (!fs.existsSync(packPath)) {
    t.skip("private local pack not present in fresh clone");
    return;
  }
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
            const keepGroup = !sql.includes("group_tag = excluded.group_tag");
            const keepSort = !sql.includes("sort_order = excluded.sort_order");
            const keepSel = !sql.includes("selected_for_release = excluded.selected_for_release");
            const keepSafety = !sql.includes("safety_tier = excluded.safety_tier");
            rows.set(item_id, {
              item_id, name, category,
              group_tag: prev && keepGroup ? prev.group_tag : group_tag,
              safety_tier: prev && keepSafety ? prev.safety_tier : safety_tier,
              selected_for_release: prev && keepSel ? prev.selected_for_release : selected_for_release,
              sort_order: prev && keepSort ? prev.sort_order : sort_order,
              zh_cols, zh_rows, en_cols, en_rows, frame_count, duration_ms, item_json, updated_at_utc,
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

  // 2b. Re-upserting without overwrite_group / overwrite_sort preserves existing group_tag & sort_order
  const reUpRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/bulk-upsert", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({
        items: [
          {
            item: {
              id: "running_pony",
              name: "小馬奔跑 v2",
              category: "pet",
              triggers: ["小馬"],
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
  assert.equal(reUpRes.status, 200);
  assert.equal(rows.get("running_pony").group_tag, "萌寵鳥類");
  assert.equal(rows.get("running_pony").sort_order, 10);
  assert.equal(rows.get("running_pony").selected_for_release, 1);

  // 2c. Explicit overwrite_group + overwrite_sort updates them when requested
  const explicitUpRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/bulk-upsert", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({
        overwrite_group: true,
        overwrite_sort: true,
        items: [
          {
            group_tag: "精選萌寵",
            sort_order: 5,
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
        ],
      }),
    }),
    env,
    {},
  );
  assert.equal(explicitUpRes.status, 200);
  assert.equal(rows.get("running_pony").group_tag, "精選萌寵");
  assert.equal(rows.get("running_pony").sort_order, 5);

  // 3. build-pack without license must fail 400; without safety_tiers must default strictly to ["safe"]
  const noLicBuild = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ pack_id: "no-lic", version: "1.0.0" }),
    }),
    env,
    {},
  );
  assert.equal(noLicBuild.status, 400);

  const badTierBuild = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ pack_id: "bad-tier", version: "1.0.0", license: "MIT", safety_tiers: ["sfae"] }),
    }),
    env,
    {},
  );
  assert.equal(badTierBuild.status, 400);

  const defaultBuild = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ pack_id: "default-safe", version: "1.0.0", license: "MIT" }),
    }),
    env,
    {},
  );
  assert.equal(defaultBuild.status, 200);
  const defaultBody = await defaultBuild.json();
  assert.equal(defaultBody.item_count, 1);
  assert.equal(defaultBody.pack.items[0].id, "running_pony");
  assert.deepEqual(defaultBody.safety_tiers, ["safe"]);

  // 4. build-pack filtered strictly by safety_tiers: ["safe"] returns ONLY running_pony
  const safeBuild = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ pack_id: "safe-only", version: "1.0.0", license: "MIT", safety_tiers: ["safe"] }),
    }),
    env,
    {},
  );
  assert.equal(safeBuild.status, 200);
  const safeBody = await safeBuild.json();
  assert.equal(safeBody.item_count, 1);
  assert.equal(safeBody.pack.items[0].id, "running_pony");
  assert.deepEqual(safeBody.tier_counts, { safe: 1, warn: 0, risk: 0 });

  // 5. build-pack with ["safe", "warn"] returns both
  const bothBuild = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      headers: authHeaders,
      body: JSON.stringify({ pack_id: "safe-warn", version: "1.0.0", license: "MIT", safety_tiers: ["safe", "warn"] }),
    }),
    env,
    {},
  );
  assert.equal(bothBuild.status, 200);
  assert.equal((await bothBuild.json()).item_count, 2);

  // 6. Invalid safety_tier on PATCH must fail 400
  const badPatch = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/pixel-catalog/nvidia_logo", {
      method: "PATCH",
      headers: authHeaders,
      body: JSON.stringify({ safety_tier: "unknown" }),
    }),
    env,
    {},
  );
  assert.equal(badPatch.status, 400);

  // 7. DELETE nvidia_logo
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

test("Pixel Studio build-pack callers always declare permissive license and support catalog handoff", () => {
  const studioJs = fs.readFileSync(new URL("../public/pixel-studio.js", import.meta.url), "utf8");
  const catalogJs = fs.readFileSync(new URL("../public/pixel-catalog.js", import.meta.url), "utf8");
  const studioBuildCalls = [...studioJs.matchAll(/fetch\("\/api\/admin\/pixel-catalog\/build-pack"/g)];
  assert.equal(studioBuildCalls.length, 2, "Expected loadLatestSafePack and URL handoff build-pack callers");
  const catalogBuildCalls = [...catalogJs.matchAll(/fetch\("\/api\/admin\/pixel-catalog\/build-pack"/g)];
  assert.equal(catalogBuildCalls.length, 2, "Expected tier export and selected export build-pack callers");
  // Every build-pack request body block must include license: "MIT"
  const licenseMatches = studioJs.match(/license:\s*"MIT"/g) || [];
  assert.ok(licenseMatches.length >= 3, `Expected license: "MIT" in safe-v1, catalog-tiers, and catalog-selected callers (found ${licenseMatches.length})`);
  assert.match(studioJs, /only_selected:\s*true/, "catalog-selected handoff must pass only_selected: true");
  assert.doesNotMatch(studioJs, /it\.loop\s*!==\s*false/, "Studio loop check must default omitted loop to false");
  assert.doesNotMatch(studioJs, /simIt\.loop\s*!==\s*false/, "Studio sim loop check must default omitted loop to false");
});

test("DELETE /api/admin/ios-wishlist/:id enforces admin auth, validates ID, returns 404 when absent, and deletes record", async () => {
  const wishRows = new Map([
    [1, { id: 1, created_at_utc: "2026-12-29T00:00:00.000Z", contact_label: "alice@example.com" }],
    [2, { id: 2, created_at_utc: "2026-12-29T01:00:00.000Z", contact_label: "bob" }],
  ]);
  const env = {
    ADMIN_API_TOKEN: "test-admin-token-0123456789abcdef",
    ADMIN_DOMAIN: "keyboardwander-admin.kiliancraft.com",
    DB: {
      prepare: (sql) => {
        const exec = (args = []) => ({
          first: async () => {
            if (sql.includes("COUNT(*)")) return { cnt: wishRows.size };
            if (sql.includes("WHERE id = ?1")) return wishRows.get(args[0]) || null;
            return null;
          },
          run: async () => {
            if (sql.startsWith("DELETE FROM ios_wishlist")) wishRows.delete(args[0]);
            return { success: true };
          },
        });
        return { ...exec([]), bind: (...args) => exec(args) };
      },
    },
  };
  const auth = { authorization: `Bearer ${env.ADMIN_API_TOKEN}` };

  // CORS preflight allows DELETE for trusted admin origin
  const corsRes = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/ios-wishlist/1", {
      method: "OPTIONS",
      headers: { origin: "https://keyboardwander-admin.kiliancraft.com" },
    }),
    env,
    {},
  );
  assert.equal(corsRes.status, 204);
  assert.ok(
    (corsRes.headers.get("access-control-allow-methods") || "").includes("DELETE"),
    "Admin CORS must allow DELETE",
  );

  // Unauthorized -> 401
  const unauth = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/ios-wishlist/1", { method: "DELETE" }),
    env,
    {},
  );
  assert.equal(unauth.status, 401);

  // Invalid ID (0) -> 400
  const invalidId = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/ios-wishlist/0", {
      method: "DELETE",
      headers: auth,
    }),
    env,
    {},
  );
  assert.equal(invalidId.status, 400);

  // Missing row -> 404
  const notFound = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/ios-wishlist/999", {
      method: "DELETE",
      headers: auth,
    }),
    env,
    {},
  );
  assert.equal(notFound.status, 404);

  // Existing row -> 200 and remaining_count decremented
  const deleted = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/admin/ios-wishlist/1", {
      method: "DELETE",
      headers: auth,
    }),
    env,
    {},
  );
  assert.equal(deleted.status, 200);
  const delBody = await deleted.json();
  assert.equal(delBody.ok, true);
  assert.equal(delBody.deleted_id, 1);
  assert.equal(delBody.remaining_count, 1);
  assert.equal(wishRows.size, 1);
  assert.equal(wishRows.has(1), false);

  // Public GET reflects updated count
  const pubGet = await worker.fetch(
    new Request("https://keyboardwander.kiliancraft.com/api/ios-wishlist"),
    env,
    {},
  );
  assert.equal(pubGet.status, 200);
  assert.equal((await pubGet.json()).count, 1);
});

test("Website localized routes serve clean URLs with Content-Language and strict CSP", async () => {
  const fetchedPaths = [];
  const env = {
    ASSETS: {
      fetch: async (req) => {
        const u = new URL(req.url);
        fetchedPaths.push(u.pathname);
        if (u.pathname === "/xx/") {
          return new Response("Not Found", { status: 404, headers: { "content-type": "text/plain" } });
        }
        return new Response(`<html>${u.pathname}</html>`, {
          status: 200,
          headers: { "content-type": "text/html; charset=utf-8" },
        });
      },
    },
  };

  // Default root sets zh-Hant
  const home = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/"), env, {});
  assert.equal(home.status, 200);
  assert.equal(home.headers.get("content-language"), "zh-Hant");
  assert.ok((home.headers.get("content-security-policy") || "").includes("default-src 'self'"));

  // /en/ rewrites to canonical / (avoiding Static Assets 307) with Content-Language: en + CSP
  const enHome = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/en/"), env, {});
  assert.equal(enHome.status, 200);
  assert.equal(enHome.headers.get("content-language"), "en");
  assert.equal(fetchedPaths.filter((p) => !p.startsWith("/i18n/")).at(-1), "/");
  assert.ok((enHome.headers.get("content-security-policy") || "").includes("default-src 'self'"));

  // /ja redirects 301 to /ja/ preserving query string
  const jaRedir = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/ja?ref=app"), env, {});
  assert.equal(jaRedir.status, 301);
  assert.equal(jaRedir.headers.get("location"), "/ja/?ref=app");
  assert.ok((jaRedir.headers.get("content-security-policy") || "").includes("default-src 'self'"));

  // /de/privacy rewrites to canonical /privacy with Content-Language: de
  const dePrivacy = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/de/privacy"), env, {});
  assert.equal(dePrivacy.status, 200);
  assert.equal(dePrivacy.headers.get("content-language"), "de");
  assert.ok(fetchedPaths.includes("/privacy"));
  assert.equal(fetchedPaths.filter((p) => !p.startsWith("/i18n/")).at(-1), "/privacy");

  // /ru/terms rewrites to canonical /terms with Content-Language: ru
  const ruTerms = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/ru/terms"), env, {});
  assert.equal(ruTerms.status, 200);
  assert.equal(ruTerms.headers.get("content-language"), "ru");
  assert.equal(fetchedPaths.filter((p) => !p.startsWith("/i18n/")).at(-1), "/terms");

  // Unknown /xx/ must NOT rewrite to /index.html
  const unknown = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/xx/"), env, {});
  assert.equal(unknown.status, 404);
  assert.equal(fetchedPaths.at(-1), "/xx/");
  assert.equal(unknown.headers.get("content-language"), null);

  // /i18n/ja.json must pass through untouched
  const jsonReq = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/i18n/ja.json"), env, {});
  assert.equal(jsonReq.status, 200);
  assert.equal(fetchedPaths.at(-1), "/i18n/ja.json");
});

test("Website localized routes inject lang, canonical, title, description, and og tags", async () => {
  const sampleHtml = [
    '<!doctype html><html lang="zh-Hant"><head>',
    '<title data-i18n="index.meta.title">中文標題</title>',
    '<meta name="description" data-i18n-attr="content:index.meta.description" content="中文描述" />',
    '<link rel="canonical" href="https://keyboardwander.kiliancraft.com/" />',
    '<meta property="og:locale" content="zh_TW" />',
    '<meta property="og:url" content="https://keyboardwander.kiliancraft.com/" />',
    '<meta property="og:title" content="中文標題" />',
    '<meta property="og:description" content="中文描述" />',
    '<meta property="og:image" content="https://keyboardwander.kiliancraft.com/screenshots/01-zhuyin-shorthand.png" />',
    '<meta name="twitter:title" content="中文標題" />',
    '<meta name="twitter:description" content="中文描述" />',
    '<meta name="twitter:image" content="https://keyboardwander.kiliancraft.com/screenshots/01-zhuyin-shorthand.png" />',
    '</head><body></body></html>',
  ].join("");
  const env = {
    PUBLIC_DOMAIN: "keyboardwander.kiliancraft.com",
    ASSETS: {
      fetch: async (req) => {
        const u = new URL(req.url);
        if (u.pathname === "/i18n/ja.json") {
          return new Response(JSON.stringify({
            "index.meta.title": "キーボード漫遊 — テストタイトル",
            "index.meta.description": "完全オフラインの \"プライバシー\" キーボード",
          }), { status: 200, headers: { "content-type": "application/json; charset=utf-8" } });
        }
        return new Response(sampleHtml, {
          status: 200,
          headers: { "content-type": "text/html; charset=utf-8" },
        });
      },
    },
  };
  const res = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/ja/"), env, {});
  assert.equal(res.status, 200);
  assert.equal(res.headers.get("content-language"), "ja");
  const body = await res.text();
  assert.ok(body.includes('<html lang="ja">'));
  assert.ok(body.includes('<link rel="canonical" href="https://keyboardwander.kiliancraft.com/ja/" />'));
  assert.ok(body.includes('<meta property="og:locale" content="ja_JP" />'));
  assert.ok(body.includes('<meta property="og:url" content="https://keyboardwander.kiliancraft.com/ja/" />'));
  assert.ok(body.includes('https://keyboardwander.kiliancraft.com/screenshots/ja/01-zhuyin-shorthand.png'));
  assert.ok(body.includes("キーボード漫遊 — テストタイトル"));
  assert.ok(body.includes("完全オフラインの &quot;プライバシー&quot; キーボード"));

  // /de/ must serve localized German screenshot og:image / twitter:image
  const deRes = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/de/"), env, {});
  assert.equal(deRes.status, 200);
  assert.equal(deRes.headers.get("content-language"), "de");
  const deBody = await deRes.text();
  assert.ok(deBody.includes('<meta property="og:locale" content="de_DE" />'));
  assert.ok(deBody.includes('https://keyboardwander.kiliancraft.com/screenshots/de/01-zhuyin-shorthand.png'));

  // /ru/ and /my/ must serve localized screenshots across all 19 locales
  const ruRes = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/ru/"), env, {});
  assert.equal(ruRes.status, 200);
  assert.equal(ruRes.headers.get("content-language"), "ru");
  const ruBody = await ruRes.text();
  assert.ok(ruBody.includes('<meta property="og:locale" content="ru_RU" />'));
  assert.ok(ruBody.includes('https://keyboardwander.kiliancraft.com/screenshots/ru/01-zhuyin-shorthand.png'));

  const myRes = await worker.fetch(new Request("https://keyboardwander.kiliancraft.com/my/"), env, {});
  assert.equal(myRes.status, 200);
  assert.equal(myRes.headers.get("content-language"), "my");
  const myBody = await myRes.text();
  assert.ok(myBody.includes('<meta property="og:locale" content="my_MM" />'));
  assert.ok(myBody.includes('https://keyboardwander.kiliancraft.com/screenshots/my/01-zhuyin-shorthand.png'));
});
