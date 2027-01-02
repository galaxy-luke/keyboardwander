(() => {
  "use strict";

  const $ = (id) => document.getElementById(id);

  const SKINS = {
    casio: { bg: "#C5D3B7", on: "#19241A", off: "rgba(25, 36, 26, 0.14)" },
    mint: { bg: "#EAF6F3", on: "#0F3D38", off: "rgba(15, 61, 56, 0.12)" },
    teal: { bg: "#102827", on: "#80F3E0", off: "rgba(128, 243, 224, 0.12)" },
    mono: { bg: "#F4F6F6", on: "#111827", off: "rgba(17, 24, 39, 0.10)" },
  };

  const ANSI16 = [
    "#000000", "#800000", "#008000", "#808000", "#000080", "#800080", "#008080", "#C0C0C0",
    "#808080", "#FF0000", "#00FF00", "#FFFF00", "#0000FF", "#FF00FF", "#00FFFF", "#FFFFFF",
  ];
  const CUBE6 = [0, 95, 135, 175, 215, 255];
  function colorHexFor256(idx) {
    const i = Math.max(0, Math.min(255, idx | 0));
    if (i < 16) return ANSI16[i];
    if (i < 232) {
      const n = i - 16;
      const r = CUBE6[Math.floor(n / 36)];
      const g = CUBE6[Math.floor((n % 36) / 6)];
      const b = CUBE6[n % 6];
      return `#${r.toString(16).padStart(2, "0")}${g.toString(16).padStart(2, "0")}${b.toString(16).padStart(2, "0")}`;
    }
    const v = 8 + (i - 232) * 10;
    const h = v.toString(16).padStart(2, "0");
    return `#${h}${h}${h}`;
  }

  function resolvePixelColor(ch, palette, skin) {
    if (!ch || ch === ".") return null;
    if (ch === "#") return skin.on;
    if (palette && Object.prototype.hasOwnProperty.call(palette, ch)) {
      return colorHexFor256(palette[ch]);
    }
    return skin.on;
  }

  // Exact mirror of updated PixelKeycapRenderer.kt & pixel-studio.js edge-to-edge wide rendering
  function drawLcdGrid(canvas, grid, frameIdx, skinKey, pixelStyle, palette) {
    const ctx = canvas.getContext("2d");
    const skin = SKINS[skinKey] || SKINS.casio;
    const w = canvas.width;
    const h = canvas.height;
    ctx.fillStyle = "#111816";
    ctx.fillRect(0, 0, w, h);

    const innerX = 1;
    const innerY = 1;
    const innerW = w - 2;
    const innerH = h - 2;
    ctx.fillStyle = skin.bg;
    ctx.fillRect(innerX, innerY, innerW, innerH);

    const artCols = Math.max(1, grid.cols || 1);
    const artRows = Math.max(1, grid.rows || 1);
    const frame = grid.frames[frameIdx % grid.frames.length] || grid.frames[0] || [];
    const isWide = artCols * 4 > artRows * 5;

    if (isWide) {
      const cellX = innerW / artCols;
      const cellY = innerH / artRows;
      const gapX = Math.max(0.25, cellX * 0.14);
      const gapY = Math.max(0.25, cellY * 0.14);
      const drawW = Math.max(0.65, cellX - gapX);
      const drawH = Math.max(0.65, cellY - gapY);
      const halfGapX = gapX / 2;
      const halfGapY = gapY / 2;
      const drawOff = Math.min(cellX, cellY) >= 2.2;
      for (let r = 0; r < artRows; r++) {
        const rowStr = frame[r] || "";
        const y = innerY + r * cellY + halfGapY;
        for (let c = 0; c < artCols; c++) {
          const ch = rowStr[c] || ".";
          const col = resolvePixelColor(ch, palette, skin);
          if (!col && !drawOff) continue;
          ctx.fillStyle = col || skin.off;
          ctx.fillRect(innerX + c * cellX + halfGapX, y, drawW, drawH);
        }
      }
    } else {
      const cell = Math.min(innerW / artCols, innerH / artRows);
      const gap = Math.max(0.25, cell * 0.14);
      const drawSz = Math.max(0.65, cell - gap);
      const halfGap = gap / 2;
      const totalCols = Math.max(artCols, Math.floor(innerW / cell));
      const totalRows = Math.max(artRows, Math.floor(innerH / cell));
      const startX = innerX + (innerW - totalCols * cell) / 2;
      const startY = innerY + (innerH - totalRows * cell) / 2;
      const offC = Math.floor((totalCols - artCols) / 2);
      const offR = Math.floor((totalRows - artRows) / 2);
      for (let r = 0; r < totalRows; r++) {
        const ar = r - offR;
        const rowStr = ar >= 0 && ar < artRows ? (frame[ar] || "") : "";
        for (let c = 0; c < totalCols; c++) {
          const ac = c - offC;
          const ch = ac >= 0 && ac < artCols ? (rowStr[ac] || ".") : ".";
          const col = resolvePixelColor(ch, palette, skin);
          ctx.fillStyle = col || skin.off;
          ctx.fillRect(startX + c * cell + halfGap, startY + r * cell + halfGap, drawSz, drawSz);
        }
      }
    }
  }

  const state = {
    entries: [], // { item_id, name, group_tag, selected_for_release, item, ... }
    activeGroup: "ALL",
    search: "",
    skin: "casio",
    playing: true,
    cardBindings: [], // { entry, zhCanvas, enCanvas, zhFrameEl, enFrameEl }
  };

  function setStatus(msg, isErr = false) {
    const el = $("pcStatusBar");
    if (!el) return;
    el.textContent = msg;
    el.className = "pc-status" + (isErr ? " err" : "");
  }

  const DEFAULT_RED_IP_IDS = new Set([
    "lich_helm", "frostmourne", "azure_eyes",
    "nvidia_logo", "amd_logo", "gemini_logo", "claude_logo", "chatgpt_logo", "tsmc_logo",
  ]);
  const DEFAULT_YELLOW_IP_IDS = new Set(["btc_logo", "eth_logo", "ada_logo"]);

  function defaultTierFor(itemId) {
    if (DEFAULT_RED_IP_IDS.has(itemId)) return "risk";
    if (DEFAULT_YELLOW_IP_IDS.has(itemId)) return "warn";
    return "safe";
  }

  function getSafetyTier(entry) {
    const t = String(entry?.safety_tier || "").toLowerCase();
    if (t === "safe" || t === "warn" || t === "risk") return t;
    return defaultTierFor(entry?.item_id || "");
  }

  function getSelectedPackTiers() {
    const out = [];
    if ($("pcTierSafe")?.checked) out.push("safe");
    if ($("pcTierWarn")?.checked) out.push("warn");
    if ($("pcTierRisk")?.checked) out.push("risk");
    return out;
  }

  function updateSummary() {
    const total = state.entries.length;
    const enc = new TextEncoder();

    // Update 3-tier counts & tier-pack preview
    const counts = { safe: 0, warn: 0, risk: 0 };
    const activeTiers = new Set(getSelectedPackTiers());
    let tierCount = 0;
    let tierBytes = 220;
    for (const e of state.entries) {
      const t = getSafetyTier(e);
      counts[t] = (counts[t] || 0) + 1;
      if (activeTiers.has(t)) {
        tierCount++;
        if (e.item) tierBytes += enc.encode(JSON.stringify(e.item)).length + 1;
      }
    }
    if ($("pcCountSafe")) $("pcCountSafe").textContent = `(${counts.safe})`;
    if ($("pcCountWarn")) $("pcCountWarn").textContent = `(${counts.warn})`;
    if ($("pcCountRisk")) $("pcCountRisk").textContent = `(${counts.risk})`;

    const prevEl = $("pcTierPackPreview");
    if (prevEl) {
      const hasRisk = activeTiers.has("risk") && counts.risk > 0;
      prevEl.className = "pc-pack-preview" + (hasRisk ? " has-risk" : "");
      prevEl.textContent =
        `將打包 ${tierCount} 款 · ${(tierBytes / 1024).toFixed(1)} KB / 1 MB` +
        (hasRisk ? " ⚠️ 含風險項目（限內測自用）" : activeTiers.size === 0 ? "（請至少勾選 1 個類別）" : "");
    }
    if ($("pcExportTiersBtn")) $("pcExportTiersBtn").disabled = tierCount === 0 || tierBytes > 1048576;
    if ($("pcOpenTiersStudioBtn")) $("pcOpenTiersStudioBtn").disabled = tierCount === 0;

    // Update individual checkbox summary
    const selected = state.entries.filter((e) => e.selected_for_release);
    const riskySel = selected.filter((e) => getSafetyTier(e) === "risk");
    const warnSel = selected.filter((e) => getSafetyTier(e) === "warn");
    const selBadge = riskySel.length > 0
      ? ` (含 ${riskySel.length} 風險!)`
      : warnSel.length > 0
        ? ` (含 ${warnSel.length} 警告)`
        : " (全安全)";
    $("pcSelectedCount").textContent = `${selected.length} / ${total} 款${selBadge}`;

    let bytes = 220;
    for (const e of selected) {
      if (e.item) bytes += enc.encode(JSON.stringify(e.item)).length + 1;
    }
    const kb = bytes / 1024;
    $("pcSelectedSize").textContent = `${kb.toFixed(1)} KB / 1 MB`;
    const fill = $("pcSizeFill");
    const pct = Math.min(100, (bytes / 1048576) * 100);
    fill.style.width = `${pct.toFixed(1)}%`;
    fill.className = "pc-meter-fill" + (bytes > 1048576 ? " over" : bytes > 880000 ? " warn" : "");

    $("pcExportSelectedBtn").disabled = selected.length === 0 || bytes > 1048576;
    $("pcOpenSelectedStudioBtn").disabled = selected.length === 0;
  }

  function filteredEntries() {
    const q = state.search.trim().toLowerCase();
    return state.entries.filter((e) => {
      if (state.activeGroup === "SELECTED" && !e.selected_for_release) return false;
      if (state.activeGroup === "TIER_SAFE" && getSafetyTier(e) !== "safe") return false;
      if (state.activeGroup === "TIER_WARN" && getSafetyTier(e) !== "warn") return false;
      if (state.activeGroup === "TIER_RISK" && getSafetyTier(e) !== "risk") return false;
      if (
        state.activeGroup !== "ALL" &&
        state.activeGroup !== "SELECTED" &&
        !state.activeGroup.startsWith("TIER_") &&
        e.group_tag !== state.activeGroup
      ) {
        return false;
      }
      if (!q) return true;
      const trigs = Array.isArray(e.item?.triggers) ? e.item.triggers.join(" ") : "";
      const hay = `${e.item_id} ${e.name} ${e.group_tag} ${trigs}`.toLowerCase();
      return hay.includes(q);
    });
  }

  async function updateSafetyTier(entry, newTier, groupEl) {
    const prev = getSafetyTier(entry);
    if (prev === newTier) return;
    entry.safety_tier = newTier;
    const syncBtns = (activeTier) => {
      groupEl.querySelectorAll(".pc-tier-opt").forEach((b) => {
        b.classList.toggle("active", b.dataset.tier === activeTier);
        b.setAttribute("aria-pressed", b.dataset.tier === activeTier ? "true" : "false");
      });
    };
    syncBtns(newTier);
    updateSummary();
    try {
      const resp = await fetch(`/api/admin/pixel-catalog/${encodeURIComponent(entry.item_id)}`, {
        method: "PATCH",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ safety_tier: newTier }),
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const label = newTier === "safe" ? "🟢 安全" : newTier === "warn" ? "🟡 警告" : "🔴 風險";
      setStatus(`已將「${entry.name}」安全類別切換為「${label}」並儲存至 D1。`);
      if (state.activeGroup.startsWith("TIER_")) renderGrid();
    } catch (err) {
      entry.safety_tier = prev;
      syncBtns(prev);
      updateSummary();
      setStatus(`儲存安全類別失敗：${err.message}`, true);
    }
  }

  async function toggleSelection(entry, checked, cardEl) {
    const prev = entry.selected_for_release;
    entry.selected_for_release = checked;
    cardEl.classList.toggle("is-selected", checked);
    updateSummary();
    try {
      const resp = await fetch(`/api/admin/pixel-catalog/${encodeURIComponent(entry.item_id)}`, {
        method: "PATCH",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ selected_for_release: checked }),
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      setStatus(`已${checked ? "勾選入版" : "取消勾選"}「${entry.name}」並儲存至 D1 資料庫。`);
    } catch (err) {
      entry.selected_for_release = prev;
      cardEl.classList.toggle("is-selected", prev);
      const cb = cardEl.querySelector('input[type="checkbox"]');
      if (cb) cb.checked = prev;
      updateSummary();
      setStatus(`儲存勾選狀態失敗：${err.message}`, true);
    }
  }

  function renderGrid() {
    const host = $("pcGrid");
    host.textContent = "";
    state.cardBindings = [];
    const list = filteredEntries();

    if (list.length === 0) {
      const empty = document.createElement("div");
      empty.style.gridColumn = "1 / -1";
      empty.style.padding = "28px";
      empty.style.textAlign = "center";
      empty.style.color = "var(--muted)";
      empty.textContent = "沒有符合篩選條件的動畫項目。";
      host.appendChild(empty);
      return;
    }

    for (const entry of list) {
      const it = entry.item;
      if (!it) continue;
      const card = document.createElement("article");
      card.className = "pc-card" + (entry.selected_for_release ? " is-selected" : "");

      const head = document.createElement("div");
      head.className = "pc-card-head";
      const titleBox = document.createElement("div");
      const h3 = document.createElement("h3");
      h3.className = "pc-card-title";
      h3.textContent = entry.name;
      const meta = document.createElement("div");
      meta.className = "pc-card-meta";
      const enDim = it.en_variant ? `${it.en_variant.cols}×${it.en_variant.rows}` : "沿用注音";
      meta.textContent = `${entry.item_id} · ${it.frames.length} 影格 @ ${it.fps} FPS (${(it.duration_ms / 1000).toFixed(1)}s) · ZH ${it.cols}×${it.rows} / EN ${enDim}`;
      titleBox.appendChild(h3);
      titleBox.appendChild(meta);

      const checkLabel = document.createElement("label");
      checkLabel.className = "pc-check-label";
      const cb = document.createElement("input");
      cb.type = "checkbox";
      cb.checked = entry.selected_for_release;
      const cbTxt = document.createElement("span");
      cbTxt.textContent = entry.selected_for_release ? "已入版" : "勾選入版";
      cb.addEventListener("change", () => {
        cbTxt.textContent = cb.checked ? "已入版" : "勾選入版";
        toggleSelection(entry, cb.checked, card);
      });
      checkLabel.appendChild(cb);
      checkLabel.appendChild(cbTxt);

      head.appendChild(titleBox);
      head.appendChild(checkLabel);
      card.appendChild(head);

      // Dual live LCD previews (Zhuyin + English)
      const pair = document.createElement("div");
      pair.className = "pc-lcd-pair";

      const zhBlock = document.createElement("div");
      zhBlock.className = "pc-lcd-block";
      const zhCap = document.createElement("div");
      zhCap.className = "pc-lcd-caption";
      const zhCapL = document.createElement("span");
      zhCapL.textContent = `注音空白鍵 (${it.cols}×${it.rows})`;
      const zhFrameEl = document.createElement("span");
      zhFrameEl.textContent = `F1/${it.frames.length}`;
      zhCap.appendChild(zhCapL);
      zhCap.appendChild(zhFrameEl);
      const zhFrameWrap = document.createElement("div");
      zhFrameWrap.className = "pc-lcd-frame";
      const zhCanvas = document.createElement("canvas");
      zhCanvas.width = 204;
      zhCanvas.height = 84;
      zhFrameWrap.appendChild(zhCanvas);
      zhBlock.appendChild(zhCap);
      zhBlock.appendChild(zhFrameWrap);

      const enGrid = it.en_variant || { cols: it.cols, rows: it.rows, frames: it.frames };
      const enBlock = document.createElement("div");
      enBlock.className = "pc-lcd-block";
      const enCap = document.createElement("div");
      enCap.className = "pc-lcd-caption";
      const enCapL = document.createElement("span");
      enCapL.textContent = `英文寬空白鍵 (${enGrid.cols}×${enGrid.rows})`;
      const enFrameEl = document.createElement("span");
      enFrameEl.textContent = `F1/${enGrid.frames.length}`;
      enCap.appendChild(enCapL);
      enCap.appendChild(enFrameEl);
      const enFrameWrap = document.createElement("div");
      enFrameWrap.className = "pc-lcd-frame";
      const enCanvas = document.createElement("canvas");
      enCanvas.width = 288;
      enCanvas.height = 84;
      enFrameWrap.appendChild(enCanvas);
      enBlock.appendChild(enCap);
      enBlock.appendChild(enFrameWrap);

      pair.appendChild(zhBlock);
      pair.appendChild(enBlock);
      card.appendChild(pair);

      // Triggers
      const trigWrap = document.createElement("div");
      trigWrap.className = "pc-triggers";
      for (const t of (it.triggers || []).slice(0, 8)) {
        const sp = document.createElement("span");
        sp.className = "pc-trig";
        sp.textContent = t;
        trigWrap.appendChild(sp);
      }
      card.appendChild(trigWrap);

      // Footer
      const foot = document.createElement("div");
      foot.className = "pc-card-foot";
      const footTags = document.createElement("div");
      footTags.className = "pc-foot-tags";
      const tag = document.createElement("span");
      tag.className = "pc-tag";
      tag.textContent = entry.group_tag;
      const curTier = getSafetyTier(entry);
      const tierGroup = document.createElement("div");
      tierGroup.className = "pc-tier-group";
      tierGroup.setAttribute("role", "group");
      tierGroup.setAttribute("aria-label", "安全層級切換");
      for (const optDef of [
        { v: "safe", t: "🟢安全" },
        { v: "warn", t: "🟡警告" },
        { v: "risk", t: "🔴風險" },
      ]) {
        const btn = document.createElement("button");
        btn.type = "button";
        btn.dataset.tier = optDef.v;
        btn.className = `pc-tier-opt ${optDef.v}` + (optDef.v === curTier ? " active" : "");
        btn.setAttribute("aria-pressed", optDef.v === curTier ? "true" : "false");
        btn.textContent = optDef.t;
        btn.addEventListener("click", () => updateSafetyTier(entry, optDef.v, tierGroup));
        tierGroup.appendChild(btn);
      }
      footTags.appendChild(tag);
      footTags.appendChild(tierGroup);
      const editLink = document.createElement("a");
      editLink.className = "pc-btn sm sec";
      editLink.href = `/pixel-studio.html?catalog_item=${encodeURIComponent(entry.item_id)}`;
      editLink.textContent = "在工作室微調 →";
      foot.appendChild(footTags);
      foot.appendChild(editLink);
      card.appendChild(foot);

      host.appendChild(card);
      state.cardBindings.push({
        entry,
        zhGrid: { cols: it.cols, rows: it.rows, frames: it.frames },
        enGrid,
        zhCanvas,
        enCanvas,
        zhFrameEl,
        enFrameEl,
        lastStep: -1,
      });
    }
    drawAllCards(performance.now(), true);
  }

  function drawAllCards(nowMs, force = false) {
    for (const b of state.cardBindings) {
      const it = b.entry.item;
      const fps = Math.max(1, Math.min(12, it.fps || 5));
      const step = state.playing ? Math.floor((nowMs / 1000) * fps) : 0;
      if (!force && step === b.lastStep) continue;
      b.lastStep = step;
      const zi = step % b.zhGrid.frames.length;
      const ei = step % b.enGrid.frames.length;
      drawLcdGrid(b.zhCanvas, b.zhGrid, zi, state.skin, it.pixel_style, it.palette);
      drawLcdGrid(b.enCanvas, b.enGrid, ei, state.skin, it.pixel_style, it.palette);
      b.zhFrameEl.textContent = `F${zi + 1}/${b.zhGrid.frames.length}`;
      b.enFrameEl.textContent = `F${ei + 1}/${b.enGrid.frames.length}`;
    }
  }

  function tick(nowMs) {
    if (state.playing && state.cardBindings.length > 0) {
      drawAllCards(nowMs, false);
    }
    requestAnimationFrame(tick);
  }

  async function loadCatalog() {
    setStatus("正在從 Cloudflare D1 載入像素動畫資料庫…");
    try {
      const resp = await fetch("/api/admin/pixel-catalog", { credentials: "same-origin", cache: "no-store" });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const data = await resp.json();
      if (!data.ok) throw new Error(data.error || "unknown_error");
      state.entries = Array.isArray(data.items) ? data.items : [];
      updateSummary();
      renderGrid();
      setStatus(`已載入 D1 動畫資料庫（共 ${state.entries.length} 款，皆含注音＋英文雙寬度）。勾選「入版」會即時寫入雲端 D1。`);
    } catch (err) {
      setStatus(`載入資料庫失敗：${err.message}`, true);
    }
  }

  async function syncDefault29Seed() {
    setStatus("正在同步 52 款預設雙寬度動畫至 D1（保留既有入版勾選）…");
    try {
      const resp = await fetch("./packs/catalog-default-v1.kwpixel.json", { credentials: "same-origin", cache: "no-store" });
      if (!resp.ok) throw new Error(`無法讀取預設圖包 (HTTP ${resp.status})`);
      const pack = await resp.json();
      const groupMap = {
        gold_coin: "動漫電玩", question_box: "動漫電玩", beating_heart: "動漫電玩",
        lich_helm: "動漫電玩", frostmourne: "動漫電玩", thunder_hammer: "動漫電玩",
        golden_staff: "動漫電玩", azure_eyes: "動漫電玩", nine_tails: "動漫電玩",
        nvidia_logo: "科技加密", amd_logo: "科技加密", gemini_logo: "科技加密",
        claude_logo: "科技加密", chatgpt_logo: "科技加密", tsmc_logo: "科技加密",
        btc_logo: "科技加密", eth_logo: "科技加密", ada_logo: "科技加密",
        taiwan_island: "台灣特色", scooter_tw: "台灣特色", garbage_truck: "台灣特色",
        taiwan_beer: "台灣特色", fried_chicken: "台灣特色", bubble_tea: "台灣特色",
        christmas_tree: "節慶祝福", firecrackers: "節慶祝福", happy_cny: "節慶祝福",
        year_2027: "節慶祝福", happy_new_year: "節慶祝福",
        running_pony: "萌寵鳥類", loka_white_horse: "萌寵鳥類", gentleman_white_horse: "萌寵鳥類", taiwan_dog: "萌寵鳥類", border_collie: "萌寵鳥類",
        husky_dog: "萌寵鳥類", spitz_dog: "萌寵鳥類", chihuahua_dog: "萌寵鳥類",
        poodle_dog: "萌寵鳥類", orange_cat: "萌寵鳥類", persian_cat: "萌寵鳥類",
        parrot_bird: "萌寵鳥類", taiwan_bulbul: "萌寵鳥類",
        shiba_dog: "萌寵鳥類", corgi_dog: "萌寵鳥類", golden_retriever: "萌寵鳥類",
        dachshund_dog: "萌寵鳥類", french_bulldog: "萌寵鳥類", samoyed_dog: "萌寵鳥類",
        calico_cat: "萌寵鳥類", tuxedo_cat: "萌寵鳥類", black_cat: "萌寵鳥類",
        ragdoll_cat: "萌寵鳥類", scottish_fold: "萌寵鳥類", british_shorthair: "萌寵鳥類",
      };
      const payload = {
        overwrite_selection: false,
        overwrite_safety: false,
        items: pack.items.map((it, idx) => ({
          item: it,
          group_tag: groupMap[it.id] || "custom",
          safety_tier: defaultTierFor(it.id),
          sort_order: (idx + 1) * 10,
        })),
      };
      const up = await fetch("/api/admin/pixel-catalog/bulk-upsert", {
        method: "POST",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(payload),
      });
      const upData = await up.json().catch(() => ({}));
      if (!up.ok || !upData.ok) throw new Error(upData.error || `HTTP ${up.status}`);
      await loadCatalog();
      setStatus(`已成功同步 ${upData.upserted} 款雙寬度動畫至 D1（既有勾選狀態完整保留）！`);
    } catch (err) {
      setStatus(`同步失敗：${err.message}`, true);
    }
  }

  async function batchSetVisibleSelection(checked) {
    const list = filteredEntries();
    if (list.length === 0) return;
    setStatus(`正在批次${checked ? "勾選" : "取消"} ${list.length} 款動畫…`);
    let okCount = 0;
    for (const entry of list) {
      if (entry.selected_for_release === checked) { okCount++; continue; }
      const resp = await fetch(`/api/admin/pixel-catalog/${encodeURIComponent(entry.item_id)}`, {
        method: "PATCH",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ selected_for_release: checked }),
      });
      if (resp.ok) {
        entry.selected_for_release = checked;
        okCount++;
      }
    }
    updateSummary();
    renderGrid();
    setStatus(`已完成批次${checked ? "勾選入版" : "取消勾選"}（${okCount}/${list.length} 款已儲存至 D1）。`);
  }

  async function selectOnlySafeGreenItems() {
    const toChange = state.entries.filter((e) => {
      const want = getSafetyTier(e) === "safe";
      return Boolean(e.selected_for_release) !== want;
    });
    if (toChange.length === 0) {
      setStatus("目前個別勾選已經完全與「🟢 安全」類別一致，無需變更。");
      return;
    }
    setStatus(`正在將個別勾選同步為「🟢 安全」類別（更新 ${toChange.length} 筆至 D1）…`);
    let okCount = 0;
    for (const entry of toChange) {
      const want = getSafetyTier(entry) === "safe";
      const resp = await fetch(`/api/admin/pixel-catalog/${encodeURIComponent(entry.item_id)}`, {
        method: "PATCH",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ selected_for_release: want }),
      });
      if (resp.ok) {
        entry.selected_for_release = want;
        okCount++;
      }
    }
    updateSummary();
    renderGrid();
    setStatus(`已同步 ${okCount} 筆個別勾選狀態至「🟢 安全」類別！`);
  }

  async function exportBySafetyTiers() {
    const tiers = getSelectedPackTiers();
    if (tiers.length === 0) {
      setStatus("請先在上方勾選至少一個打包類別（安全／警告／風險）。", true);
      return;
    }
    const tierSlug = tiers.join("-");
    setStatus(`正在由 D1 依類別 [${tiers.join(", ")}] 打包 .kwpixel.json…`);
    try {
      const resp = await fetch("/api/admin/pixel-catalog/build-pack", {
        method: "POST",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({
          pack_id: `catalog-${tierSlug}-v1`,
          version: "1.0.0",
          title: `鍵盤漫遊像素包（${tiers.map((t) => t === "safe" ? "安全" : t === "warn" ? "警告" : "風險").join("＋")}）`,
          safety_tiers: tiers,
          license: "MIT",
        }),
      });
      const data = await resp.json().catch(() => ({}));
      if (!resp.ok || !data.ok) throw new Error(data.error || `HTTP ${resp.status}`);
      if (data.over_limit) {
        setStatus(`所選類別總大小 ${(data.size_bytes / 1024).toFixed(1)} KB 超過 1 MB 上限。`, true);
        return;
      }
      const compact = JSON.stringify(data.pack);
      const blob = new Blob([compact], { type: "application/json;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `${data.pack.pack_id}-v${data.pack.version}.kwpixel.json`;
      a.click();
      URL.revokeObjectURL(url);
      setStatus(`已依分類 [${tiers.join("+")}] 打包匯出 ${data.item_count} 款動畫（${(data.size_bytes / 1024).toFixed(1)} KB / 1 MB）！`);
    } catch (err) {
      setStatus(`分類打包失敗：${err.message}`, true);
    }
  }

  async function exportSelectedPack() {
    setStatus("正在由 D1 組裝已勾選入版圖包…");
    try {
      const resp = await fetch("/api/admin/pixel-catalog/build-pack", {
        method: "POST",
        credentials: "same-origin",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({
          pack_id: "selected-release-v1",
          version: "1.0.0",
          title: "鍵盤漫遊已勾選入版像素動畫包",
          only_selected: true,
          safety_tiers: ["safe"],
          license: "MIT",
        }),
      });
      const data = await resp.json().catch(() => ({}));
      if (!resp.ok || !data.ok) throw new Error(data.error || `HTTP ${resp.status}`);
      if (data.over_limit) {
        setStatus(`已勾選項目總大小 ${(data.size_bytes / 1024).toFixed(1)} KB 超過 1 MB 上限，請先減少勾選項目。`, true);
        return;
      }
      const compact = JSON.stringify(data.pack);
      const blob = new Blob([compact], { type: "application/json;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `${data.pack.pack_id}-v${data.pack.version}.kwpixel.json`;
      a.click();
      URL.revokeObjectURL(url);
      setStatus(`已匯出 ${data.item_count} 款入版動畫（${(data.size_bytes / 1024).toFixed(1)} KB / 1 MB）！`);
    } catch (err) {
      setStatus(`匯出失敗：${err.message}`, true);
    }
  }

  $("pcGroupTabs").addEventListener("click", (e) => {
    const btn = e.target.closest("[data-group]");
    if (!btn) return;
    state.activeGroup = btn.getAttribute("data-group");
    document.querySelectorAll("#pcGroupTabs .pc-tab").forEach((b) => {
      b.classList.toggle("active", b === btn);
    });
    renderGrid();
  });

  $("pcSearchInput").addEventListener("input", (e) => {
    state.search = e.target.value || "";
    renderGrid();
  });

  $("pcSkinSelect").addEventListener("change", (e) => {
    state.skin = e.target.value || "casio";
    drawAllCards(performance.now(), true);
  });

  $("pcTogglePlayBtn").addEventListener("click", () => {
    state.playing = !state.playing;
    $("pcTogglePlayBtn").textContent = state.playing ? "⏸ 暫停動畫" : "▶ 繼續播放";
    if (!state.playing) drawAllCards(performance.now(), true);
  });

  for (const id of ["pcTierSafe", "pcTierWarn", "pcTierRisk"]) {
    $(id)?.addEventListener("change", updateSummary);
  }
  $("pcExportTiersBtn")?.addEventListener("click", exportBySafetyTiers);
  $("pcOpenTiersStudioBtn")?.addEventListener("click", () => {
    const tiers = getSelectedPackTiers();
    if (tiers.length === 0) {
      setStatus("請先在上方勾選至少一個打包類別（安全／警告／風險）。", true);
      return;
    }
    window.location.href = `/pixel-studio.html?pack=catalog-tiers&tiers=${encodeURIComponent(tiers.join(","))}`;
  });
  $("pcSelectSafeBtn").addEventListener("click", selectOnlySafeGreenItems);
  $("pcSelectAllBtn").addEventListener("click", () => batchSetVisibleSelection(true));
  $("pcClearAllBtn").addEventListener("click", () => batchSetVisibleSelection(false));
  $("pcSyncSeedBtn").addEventListener("click", syncDefault29Seed);
  $("pcExportSelectedBtn").addEventListener("click", exportSelectedPack);
  $("pcOpenSelectedStudioBtn").addEventListener("click", () => {
    window.location.href = "/pixel-studio.html?pack=catalog-selected";
  });

  loadCatalog();
  requestAnimationFrame(tick);
})();
