/**
 * Keyboard-Wander Pixel Art Studio (kw-pixel-v1)
 * Zero external dependencies, strict CSP safe, reusable across Admin Console & future public DIY page.
 */
(() => {
  "use strict";

  const LIMITS = {
    SCHEMA: "kw-pixel-v1",
    MAX_BYTES: 262144,
    MAX_ITEMS: 200,
    MIN_COLS: 3,
    MAX_COLS: 32,
    MIN_ROWS: 3,
    MAX_ROWS: 12,
    MAX_FRAMES: 16,
    MIN_FPS: 1,
    MAX_FPS: 12,
    MIN_DUR: 600,
    MAX_DUR: 5000,
    MAX_TRIGGERS: 16,
    MAX_TRIGGER_LEN: 16,
  };

  const SKINS = {
    casio: { bg: "#c5d3b7", on: "#19241a", off: "rgba(25, 36, 26, 0.11)", onion: "rgba(25, 36, 26, 0.28)", grid: "rgba(25, 36, 26, 0.14)" },
    mint:  { bg: "#e8f5f2", on: "#0f5c54", off: "rgba(15, 92, 84, 0.09)", onion: "rgba(15, 92, 84, 0.25)", grid: "rgba(15, 92, 84, 0.14)" },
    teal:  { bg: "#102026", on: "#5eead4", off: "rgba(94, 234, 212, 0.08)", onion: "rgba(94, 234, 212, 0.25)", grid: "rgba(94, 234, 212, 0.13)" },
    mono:  { bg: "#f8fafc", on: "#0f172a", off: "rgba(15, 23, 42, 0.08)", onion: "rgba(15, 23, 42, 0.24)", grid: "rgba(15, 23, 42, 0.13)" },
  };

  const STARTER_PACK = {
    "schema": "kw-pixel-v1",
    "pack_id": "classic-lcd-v1",
    "version": "1.1.0",
    "title": "經典液晶點陣精選包（開發者預設 6 款）",
    "description": "復古黑白液晶點陣動畫：小馬、台灣、聖誕樹、小鴨、機車、薩爾達三角神力。100% 離線宣告式純資料。",
    "author": "Keyboard-Wander",
    "license": "MIT",
    "default_grid": { "cols": 16, "rows": 10 },
    "items": [
      {
        "id": "pony",
        "name": "小馬",
        "category": "custom",
        "triggers": ["小馬", "馬兒", "騎馬", "pony", "horse"],
        "cols": 16,
        "rows": 10,
        "fps": 4,
        "duration_ms": 2400,
        "loop": true,
        "pixel_style": "lcd_square",
        "frames": [
          [
            "...........##...",
            "..........###...",
            ".........#####..",
            ".#......###.##..",
            ".##...########..",
            "..###########...",
            "...#########....",
            "...##.....##....",
            "..##.......##...",
            "..#.........#..."
          ],
          [
            "...........##...",
            "..........###...",
            ".........#####..",
            ".##.....###.##..",
            "..##..########..",
            "...##########...",
            "...#########....",
            "....##...##.....",
            "...##.....##....",
            "...#.......#...."
          ]
        ]
      },
      {
        "id": "taiwan",
        "name": "台灣",
        "category": "custom",
        "triggers": ["台灣", "臺灣", "寶島", "台灣加油", "taiwan"],
        "cols": 11,
        "rows": 11,
        "fps": 2,
        "duration_ms": 2600,
        "loop": true,
        "pixel_style": "lcd_square",
        "frames": [
          [
            "......###..",
            ".....####..",
            "....#####..",
            "...######..",
            "..#######..",
            "..######...",
            "..######...",
            "..#####....",
            "...####....",
            "....###....",
            ".....#....."
          ],
          [
            "......###..",
            ".....####..",
            "....#####..",
            "...######..",
            "#..######..",
            "..######...",
            "..######...",
            "..#####.#..",
            "...####....",
            "....###....",
            ".....#....."
          ]
        ]
      },
      {
        "id": "xmas_tree",
        "name": "聖誕樹",
        "category": "festival",
        "triggers": ["聖誕樹", "聖誕快樂", "聖誕", "耶誕", "xmas", "christmas"],
        "cols": 11,
        "rows": 10,
        "fps": 3,
        "duration_ms": 2600,
        "loop": true,
        "pixel_style": "lcd_square",
        "frames": [
          [
            ".....#.....",
            "....###....",
            "...##.##...",
            "..###.###..",
            "...#####...",
            "..##.#.##..",
            ".###.#.###.",
            "##.#####.##",
            "....###....",
            "....###...."
          ],
          [
            "...#.#.#...",
            "....###....",
            "...#####...",
            "..#.###.#..",
            "...#.###...",
            "..###.###..",
            ".##.###.##.",
            "####.#.####",
            "....###....",
            "....###...."
          ]
        ]
      },
      {
        "id": "duck",
        "name": "小鴨",
        "category": "custom",
        "triggers": ["小鴨", "鴨子", "黃色小鴨", "duck"],
        "cols": 12,
        "rows": 9,
        "fps": 3,
        "duration_ms": 2400,
        "loop": true,
        "pixel_style": "lcd_square",
        "frames": [
          [
            ".....###....",
            "....##.##...",
            "....######..",
            "....####.#..",
            ".#..####....",
            ".########...",
            ".########...",
            "..######....",
            ".#..#..#..#."
          ],
          [
            ".....###....",
            "....#####...",
            "....##.###..",
            "....####....",
            ".##.####....",
            ".########...",
            ".########...",
            "..######....",
            "..#..#..#..."
          ]
        ]
      },
      {
        "id": "scooter",
        "name": "機車",
        "category": "custom",
        "triggers": ["機車", "摩托車", "小綿羊", "騎車", "scooter", "moto"],
        "cols": 18,
        "rows": 10,
        "fps": 4,
        "duration_ms": 2400,
        "loop": true,
        "pixel_style": "lcd_square",
        "frames": [
          [
            "............##....",
            "...........###....",
            "............##.#..",
            "....#####...###...",
            "...######...###...",
            "..#..####...####..",
            "..#.#####...####..",
            "...#############..",
            "..#...#.....#...#.",
            "...###.......###.."
          ],
          [
            "............##.#..",
            "...........###....",
            "............##....",
            "....#####...###...",
            "...######...###...",
            ".#...####...####..",
            "....#####...####..",
            "...#############..",
            "..#..##.#...#.##.#",
            "...###.......###.."
          ]
        ]
      },
      {
        "id": "zelda_triforce",
        "name": "薩爾達(三角形)",
        "category": "custom",
        "triggers": ["薩爾達", "三角形", "三角神力", "塞爾達", "zelda", "triforce"],
        "cols": 15,
        "rows": 9,
        "fps": 3,
        "duration_ms": 2600,
        "loop": true,
        "pixel_style": "lcd_square",
        "frames": [
          [
            ".......#.......",
            "......###......",
            ".....#####.....",
            "....#######....",
            "...#.......#...",
            "..###.....###..",
            ".#####...#####.",
            "#######.#######",
            "..............."
          ],
          [
            "...#...#...#...",
            "......#.#......",
            ".....##.##.....",
            "....#######....",
            "...#.......#...",
            "..#.#.....#.#..",
            ".##.##...##.##.",
            "#######.#######",
            "..............."
          ]
        ]
      }
    ]
  };

  function deepClone(obj) {
    return JSON.parse(JSON.stringify(obj));
  }

  function makeBlankFrame(cols, rows) {
    return Array.from({ length: rows }, () => ".".repeat(cols));
  }

  function clampInt(val, min, max, fallback) {
    const n = Number.parseInt(val, 10);
    if (!Number.isFinite(n)) return fallback;
    return Math.max(min, Math.min(max, n));
  }

  function resizeFrame(frame, newCols, newRows) {
    const oldRows = frame.length;
    const oldCols = oldRows > 0 ? frame[0].length : 0;
    const out = Array.from({ length: newRows }, () => Array(newCols).fill("."));
    const offY = Math.floor((newRows - oldRows) / 2);
    const offX = Math.floor((newCols - oldCols) / 2);
    for (let r = 0; r < oldRows; r++) {
      const nr = r + offY;
      if (nr < 0 || nr >= newRows) continue;
      for (let c = 0; c < oldCols; c++) {
        const nc = c + offX;
        if (nc < 0 || nc >= newCols) continue;
        out[nr][nc] = frame[r][c] === "#" ? "#" : ".";
      }
    }
    return out.map((row) => row.join(""));
  }

  function validatePack(pack) {
    const errors = [];
    if (!pack || typeof pack !== "object" || Array.isArray(pack)) {
      return { ok: false, errors: ["JSON 根節點必須為物件"], bytes: 0 };
    }
    const allowedRootKeys = new Set(["schema", "pack_id", "version", "title", "description", "author", "license", "default_grid", "items"]);
    const allowedGridKeys = new Set(["cols", "rows"]);
    const allowedItemKeys = new Set(["id", "name", "category", "triggers", "cols", "rows", "fps", "duration_ms", "loop", "pixel_style", "frames"]);
    const allowedCategories = new Set(["greeting", "festival", "yijing", "mood", "food", "custom"]);
    const allowedStyles = new Set(["lcd_square", "lcd_round", "matrix_dot"]);
    for (const k of Object.keys(pack)) {
      if (!allowedRootKeys.has(k)) errors.push(`根物件含未允許欄位「${k}」`);
    }
    if (pack.schema !== LIMITS.SCHEMA) errors.push(`schema 必須為 "${LIMITS.SCHEMA}"`);
    if (typeof pack.pack_id !== "string" || pack.pack_id !== pack.pack_id.trim() || !/^[a-z0-9][a-z0-9-]{1,47}$/.test(pack.pack_id)) {
      errors.push("pack_id 僅允許小寫英數與連字號（2–48 碼，不可含前後空白）");
    }
    if (typeof pack.version !== "string" || pack.version !== pack.version.trim() || !/^[0-9]+\.[0-9]+\.[0-9]+$/.test(pack.version)) {
      errors.push("version 必須符合 X.Y.Z 格式（不可含前後空白）");
    }
    if (typeof pack.title !== "string" || pack.title !== pack.title.trim() || pack.title.length === 0 || pack.title.length > 64) {
      errors.push("title 不可為空、上限 64 字且不可含前後空白");
    }
    if (pack.description !== undefined && (typeof pack.description !== "string" || pack.description.length > 200)) {
      errors.push("description 必須為字串且上限 200 字");
    }
    if (pack.author !== undefined && (typeof pack.author !== "string" || pack.author.length > 48)) {
      errors.push("author 必須為字串且上限 48 字");
    }
    if (pack.license !== undefined && (typeof pack.license !== "string" || pack.license.length > 48)) {
      errors.push("license 必須為字串且上限 48 字");
    }
    if (pack.default_grid !== undefined) {
      if (!pack.default_grid || typeof pack.default_grid !== "object" || Array.isArray(pack.default_grid)) {
        errors.push("default_grid 必須為物件");
      } else {
        for (const k of Object.keys(pack.default_grid)) {
          if (!allowedGridKeys.has(k)) errors.push(`default_grid 含未允許欄位「${k}」`);
        }
        if (!Number.isInteger(pack.default_grid.cols) || pack.default_grid.cols < LIMITS.MIN_COLS || pack.default_grid.cols > LIMITS.MAX_COLS) {
          errors.push("default_grid.cols 超界");
        }
        if (!Number.isInteger(pack.default_grid.rows) || pack.default_grid.rows < LIMITS.MIN_ROWS || pack.default_grid.rows > LIMITS.MAX_ROWS) {
          errors.push("default_grid.rows 超界");
        }
      }
    }
    if (!Array.isArray(pack.items) || pack.items.length === 0 || pack.items.length > LIMITS.MAX_ITEMS) {
      errors.push(`items 須為 1..${LIMITS.MAX_ITEMS} 組`);
    } else {
      const seenIds = new Set();
      pack.items.forEach((it, idx) => {
        const pfx = `第 ${idx + 1} 組`;
        if (!it || typeof it !== "object" || Array.isArray(it)) {
          errors.push(`${pfx} 必須為物件`);
          return;
        }
        for (const k of Object.keys(it)) {
          if (!allowedItemKeys.has(k)) errors.push(`${pfx} 含未允許欄位「${k}」`);
        }
        const itemId = typeof it.id === "string" ? it.id : "";
        if (itemId !== itemId.trim() || !/^[a-z0-9_]{1,48}$/.test(itemId)) {
          errors.push(`${pfx} id 僅允許小寫英數與底線（不可含前後空白）`);
        } else if (seenIds.has(itemId)) {
          errors.push(`${pfx} id「${itemId}」重複`);
        } else {
          seenIds.add(itemId);
        }
        if (typeof it.name !== "string" || it.name !== it.name.trim() || it.name.length === 0 || it.name.length > 48) errors.push(`${pfx} 顯示名稱長度須為 1..48 且不可含前後空白`);
        if (it.category !== undefined && !allowedCategories.has(it.category)) errors.push(`${pfx} category 無效`);
        if (it.fps !== undefined && (!Number.isInteger(it.fps) || it.fps < LIMITS.MIN_FPS || it.fps > LIMITS.MAX_FPS)) {
          errors.push(`${pfx} fps 須為 ${LIMITS.MIN_FPS}..${LIMITS.MAX_FPS} 整數`);
        }
        if (it.duration_ms !== undefined && (!Number.isInteger(it.duration_ms) || it.duration_ms < LIMITS.MIN_DUR || it.duration_ms > LIMITS.MAX_DUR)) {
          errors.push(`${pfx} duration_ms 須為 ${LIMITS.MIN_DUR}..${LIMITS.MAX_DUR} 整數`);
        }
        if (it.loop !== undefined && typeof it.loop !== "boolean") errors.push(`${pfx} loop 須為布林值`);
        if (it.pixel_style !== undefined && !allowedStyles.has(it.pixel_style)) errors.push(`${pfx} pixel_style 無效`);
        if (!Array.isArray(it.triggers) || it.triggers.length === 0 || it.triggers.length > LIMITS.MAX_TRIGGERS) {
          errors.push(`${pfx} 須有 1..${LIMITS.MAX_TRIGGERS} 個觸發詞`);
        } else {
          const seenTrigs = new Set();
          for (const t of it.triggers) {
            if (typeof t !== "string" || t !== t.trim() || t.length < 1 || t.length > LIMITS.MAX_TRIGGER_LEN) {
              errors.push(`${pfx} 觸發詞長度須為 1..${LIMITS.MAX_TRIGGER_LEN} 且不可含前後空白`);
              break;
            }
            if (seenTrigs.has(t)) {
              errors.push(`${pfx} 觸發詞「${t}」重複`);
              break;
            }
            seenTrigs.add(t);
          }
        }
        const cols = it.cols;
        const rows = it.rows;
        if (!Number.isInteger(cols) || cols < LIMITS.MIN_COLS || cols > LIMITS.MAX_COLS) {
          errors.push(`${pfx} cols 須介於 ${LIMITS.MIN_COLS}..${LIMITS.MAX_COLS}`);
        }
        if (!Number.isInteger(rows) || rows < LIMITS.MIN_ROWS || rows > LIMITS.MAX_ROWS) {
          errors.push(`${pfx} rows 須介於 ${LIMITS.MIN_ROWS}..${LIMITS.MAX_ROWS}`);
        }
        if (!Array.isArray(it.frames) || it.frames.length === 0 || it.frames.length > LIMITS.MAX_FRAMES) {
          errors.push(`${pfx} frames 須為 1..${LIMITS.MAX_FRAMES} 格`);
        } else {
          it.frames.forEach((f, fIdx) => {
            if (!Array.isArray(f) || f.length !== rows) {
              errors.push(`${pfx} 影格 ${fIdx + 1} 列數須為 ${rows}`);
              return;
            }
            for (let r = 0; r < f.length; r++) {
              if (typeof f[r] !== "string" || f[r].length !== cols || !/^[.#]+$/.test(f[r])) {
                errors.push(`${pfx} 影格 ${fIdx + 1} 第 ${r + 1} 列格式無效`);
                break;
              }
            }
          });
        }
      });
    }
    const jsonText = JSON.stringify(pack, null, 2);
    const bytes = new TextEncoder().encode(jsonText).length;
    if (bytes > LIMITS.MAX_BYTES) {
      errors.push(`檔案大小 ${(bytes / 1024).toFixed(1)} KB 超過上限 256 KB`);
    }
    return { ok: errors.length === 0, errors, bytes, jsonText };
  }

  function renderMatrix(canvas, frame, cols, rows, skinKey, pixelStyle, options = {}) {
    const ctx = canvas.getContext("2d");
    const skin = SKINS[skinKey] || SKINS.casio;
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = skin.bg;
    ctx.fillRect(0, 0, w, h);

    const pad = options.pad ?? 6;
    const cell = Math.floor(Math.min((w - pad * 2) / cols, (h - pad * 2) / rows));
    if (cell <= 0) return { padX: 0, padY: 0, cell: 1 };
    const gridW = cell * cols;
    const gridH = cell * rows;
    const padX = Math.floor((w - gridW) / 2);
    const padY = Math.floor((h - gridH) / 2);
    const gap = Math.max(1, Math.floor(cell * 0.14));
    const drawSz = Math.max(1, cell - gap);
    const onionFrame = options.onionFrame || null;

    for (let r = 0; r < rows; r++) {
      const rowStr = frame[r] || "";
      const onionRow = onionFrame ? (onionFrame[r] || "") : "";
      for (let c = 0; c < cols; c++) {
        const on = rowStr[c] === "#";
        const onion = !on && onionRow[c] === "#";
        const x = padX + c * cell + Math.floor(gap / 2);
        const y = padY + r * cell + Math.floor(gap / 2);

        ctx.fillStyle = on ? skin.on : (onion ? skin.onion : skin.off);
        if (pixelStyle === "matrix_dot") {
          ctx.beginPath();
          ctx.arc(x + drawSz / 2, y + drawSz / 2, drawSz * 0.46, 0, Math.PI * 2);
          ctx.fill();
        } else if (pixelStyle === "lcd_round") {
          const rad = Math.max(1.5, drawSz * 0.28);
          ctx.beginPath();
          ctx.roundRect(x, y, drawSz, drawSz, rad);
          ctx.fill();
        } else {
          ctx.fillRect(x, y, drawSz, drawSz);
        }
      }
    }

    if (options.showGrid && cell >= 12) {
      ctx.strokeStyle = skin.grid;
      ctx.lineWidth = 1;
      for (let c = 0; c <= cols; c++) {
        const gx = padX + c * cell + 0.5;
        ctx.beginPath();
        ctx.moveTo(gx, padY);
        ctx.lineTo(gx, padY + gridH);
        ctx.stroke();
      }
      for (let r = 0; r <= rows; r++) {
        const gy = padY + r * cell + 0.5;
        ctx.beginPath();
        ctx.moveTo(padX, gy);
        ctx.lineTo(padX + gridW, gy);
        ctx.stroke();
      }
    }

    return { padX, padY, cell };
  }

  // ---- Studio State ----
  const state = {
    pack: deepClone(STARTER_PACK),
    selectedItemIdx: 0,
    selectedFrameIdx: 0,
    tool: "draw",
    onionSkin: true,
    skin: "casio",
    playing: true,
    animFrameIdx: 0,
    lastAnimMs: 0,
    undoStack: [],
    painting: false,
    paintValue: "#",
    lastPaintedKey: "",
    editGeo: { padX: 0, padY: 0, cell: 24 },
    simMatch: null,
    simUntilMs: 0,
    simFrameIdx: 0,
    simLastMs: 0,
  };

  const $ = (id) => document.getElementById(id);

  function currentItem() {
    return state.pack.items[state.selectedItemIdx] || state.pack.items[0];
  }

  function currentFrame() {
    const it = currentItem();
    return it.frames[state.selectedFrameIdx] || it.frames[0];
  }

  function setStatus(msg, isErr = false) {
    const bar = $("psStatusBar");
    bar.textContent = msg;
    bar.classList.toggle("err", isErr);
  }

  function pushUndo() {
    const it = currentItem();
    state.undoStack.push({
      itemIdx: state.selectedItemIdx,
      frameIdx: state.selectedFrameIdx,
      cols: it.cols,
      rows: it.rows,
      frames: deepClone(it.frames),
    });
    if (state.undoStack.length > 30) state.undoStack.shift();
  }

  function applyUndo() {
    const snap = state.undoStack.pop();
    if (!snap) {
      setStatus("沒有可復原的繪圖步驟。");
      return;
    }
    const it = state.pack.items[snap.itemIdx];
    if (!it) return;
    state.selectedItemIdx = snap.itemIdx;
    it.cols = snap.cols;
    it.rows = snap.rows;
    it.frames = snap.frames;
    state.selectedFrameIdx = Math.min(snap.frameIdx, it.frames.length - 1);
    renderAll();
    setStatus("已復原上一步修改。");
  }

  function syncPackMetaInputs() {
    $("psPackId").value = state.pack.pack_id || "";
    $("psPackVer").value = state.pack.version || "";
    $("psPackTitle").value = state.pack.title || "";
    $("psPackAuthor").value = state.pack.author || "";
    $("psPackLicense").value = state.pack.license || "";
    $("psPackDesc").value = state.pack.description || "";
    $("psPackSummary").textContent = `${state.pack.pack_id} · v${state.pack.version}`;
  }

  function syncItemInputs() {
    const it = currentItem();
    $("psEditorTitle").textContent = it.name || it.id;
    $("psGridBadge").textContent = `${it.cols} × ${it.rows} · ${it.frames.length} 影格 · ${it.fps} FPS · ${it.duration_ms} ms`;
    $("psItemId").value = it.id;
    $("psItemName").value = it.name;
    $("psItemCategory").value = it.category || "custom";
    $("psItemTriggers").value = (it.triggers || []).join(", ");
    $("psItemCols").value = it.cols;
    $("psItemRows").value = it.rows;
    $("psItemFps").value = it.fps;
    $("psItemDur").value = it.duration_ms;
    $("psItemStyle").value = it.pixel_style || "lcd_square";
    $("psItemLoop").checked = it.loop !== false;
    $("psFrameCount").textContent = `${state.selectedFrameIdx + 1} / ${it.frames.length}`;
  }

  function renderItemList() {
    const list = $("psItemList");
    list.innerHTML = "";
    state.pack.items.forEach((it, idx) => {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "ps-item-card" + (idx === state.selectedItemIdx ? " active" : "");
      const thumb = document.createElement("canvas");
      thumb.className = "ps-item-thumb";
      thumb.width = 44;
      thumb.height = 30;
      renderMatrix(thumb, it.frames[0], it.cols, it.rows, "casio", it.pixel_style, { pad: 2 });

      const meta = document.createElement("div");
      meta.className = "ps-item-meta";
      const nameEl = document.createElement("div");
      nameEl.className = "ps-item-name";
      nameEl.textContent = it.name;
      const trigEl = document.createElement("div");
      trigEl.className = "ps-item-trigs";
      trigEl.textContent = (it.triggers || []).join(" · ");
      meta.appendChild(nameEl);
      meta.appendChild(trigEl);

      btn.appendChild(thumb);
      btn.appendChild(meta);
      btn.addEventListener("click", () => {
        state.selectedItemIdx = idx;
        state.selectedFrameIdx = 0;
        state.animFrameIdx = 0;
        renderAll();
      });
      list.appendChild(btn);
    });
  }

  function renderEditCanvas() {
    const it = currentItem();
    const canvas = $("psEditCanvas");
    const targetCell = clampInt(Math.floor(520 / Math.max(it.cols, 11)), 16, 40, 28);
    const pad = 10;
    const w = it.cols * targetCell + pad * 2;
    const h = it.rows * targetCell + pad * 2;
    if (canvas.width !== w || canvas.height !== h) {
      canvas.width = w;
      canvas.height = h;
    }
    const onion = state.onionSkin && state.selectedFrameIdx > 0
      ? it.frames[state.selectedFrameIdx - 1]
      : null;
    state.editGeo = renderMatrix(
      canvas,
      currentFrame(),
      it.cols,
      it.rows,
      state.skin,
      it.pixel_style,
      { pad, showGrid: true, onionFrame: onion },
    );
    $("psAsciiPreview").textContent = currentFrame().join("\n");
  }

  function renderFrameStrip() {
    const it = currentItem();
    const strip = $("psFrameStrip");
    strip.innerHTML = "";
    it.frames.forEach((frame, idx) => {
      const tile = document.createElement("button");
      tile.type = "button";
      tile.className = "ps-frame-tile" + (idx === state.selectedFrameIdx ? " active" : "");
      const c = document.createElement("canvas");
      c.width = 66;
      c.height = 42;
      renderMatrix(c, frame, it.cols, it.rows, state.skin, it.pixel_style, { pad: 3 });
      const lbl = document.createElement("span");
      lbl.textContent = `格 ${idx + 1}`;
      tile.appendChild(c);
      tile.appendChild(lbl);
      tile.addEventListener("click", () => {
        state.selectedFrameIdx = idx;
        renderAll();
      });
      strip.appendChild(tile);
    });
  }

  function renderValidation() {
    const res = validatePack(state.pack);
    const badge = $("psValidBadge");
    const details = $("psValidDetails");
    badge.textContent = res.ok ? "PASS" : "ERROR";
    badge.className = "ps-badge " + (res.ok ? "ok" : "err");
    if (res.ok) {
      details.textContent = `${(res.bytes / 1024).toFixed(2)} KB / 256 KB · 共 ${state.pack.items.length} / ${LIMITS.MAX_ITEMS} 組圖案 · 符合 kw-pixel-v1 零程式碼規範`;
    } else {
      details.textContent = res.errors.slice(0, 3).join("；");
    }
    $("psPackSummary").textContent = `${state.pack.pack_id} · v${state.pack.version}`;
  }

  function renderPreviewFrame() {
    const it = currentItem();
    const idx = state.playing ? (state.animFrameIdx % it.frames.length) : state.selectedFrameIdx;
    const frame = it.frames[idx] || it.frames[0];
    renderMatrix($("psPreviewCanvas"), frame, it.cols, it.rows, state.skin, it.pixel_style, { pad: 6 });
    $("psPreviewLabel").textContent = String(it.id || "").toUpperCase();
    $("psPreviewFrameIdx").textContent = `F${idx + 1}/${it.frames.length}`;
  }

  function renderAll() {
    syncItemInputs();
    renderItemList();
    renderEditCanvas();
    renderFrameStrip();
    renderPreviewFrame();
    renderValidation();
  }

  // ---- Canvas Painting ----
  function cellFromEvent(ev) {
    const canvas = $("psEditCanvas");
    const rect = canvas.getBoundingClientRect();
    const scaleX = canvas.width / rect.width;
    const scaleY = canvas.height / rect.height;
    const x = (ev.clientX - rect.left) * scaleX;
    const y = (ev.clientY - rect.top) * scaleY;
    const col = Math.floor((x - state.editGeo.padX) / state.editGeo.cell);
    const row = Math.floor((y - state.editGeo.padY) / state.editGeo.cell);
    const it = currentItem();
    if (col < 0 || col >= it.cols || row < 0 || row >= it.rows) return null;
    return { row, col };
  }

  function paintCell(row, col, val) {
    const key = `${row},${col}`;
    if (state.lastPaintedKey === key) return;
    state.lastPaintedKey = key;
    const frame = currentFrame();
    const rowStr = frame[row];
    if (rowStr[col] === val) return;
    frame[row] = rowStr.slice(0, col) + val + rowStr.slice(col + 1);
    renderEditCanvas();
    renderFrameStrip();
    renderItemList();
    renderPreviewFrame();
    renderValidation();
  }

  function setupCanvasEvents() {
    const canvas = $("psEditCanvas");
    canvas.addEventListener("contextmenu", (e) => e.preventDefault());
    canvas.addEventListener("pointerdown", (e) => {
      const pos = cellFromEvent(e);
      if (!pos) return;
      canvas.setPointerCapture(e.pointerId);
      pushUndo();
      state.painting = true;
      state.lastPaintedKey = "";
      if (e.button === 2 || state.tool === "erase") {
        state.paintValue = ".";
      } else {
        const curChar = currentFrame()[pos.row][pos.col];
        state.paintValue = curChar === "#" ? "." : "#";
      }
      paintCell(pos.row, pos.col, state.paintValue);
    });
    canvas.addEventListener("pointermove", (e) => {
      if (!state.painting) return;
      const pos = cellFromEvent(e);
      if (!pos) return;
      paintCell(pos.row, pos.col, state.paintValue);
    });
    const endPaint = () => {
      state.painting = false;
      state.lastPaintedKey = "";
    };
    canvas.addEventListener("pointerup", endPaint);
    canvas.addEventListener("pointercancel", endPaint);
  }

  // ---- Transform Helpers ----
  function transformCurrentFrame(fn, label) {
    pushUndo();
    const it = currentItem();
    it.frames[state.selectedFrameIdx] = fn(currentFrame(), it.cols, it.rows);
    renderAll();
    setStatus(label);
  }

  function shiftFrame(frame, cols, rows, dx, dy) {
    const out = makeBlankFrame(cols, rows).map((r) => r.split(""));
    for (let r = 0; r < rows; r++) {
      for (let c = 0; c < cols; c++) {
        const nr = r + dy;
        const nc = c + dx;
        if (nr >= 0 && nr < rows && nc >= 0 && nc < cols) {
          out[nr][nc] = frame[r][c];
        }
      }
    }
    return out.map((r) => r.join(""));
  }

  // ---- Trigger Simulator ----
  function findMatchingItem(text) {
    const norm = String(text || "").trim().toLowerCase();
    if (!norm) return null;
    let best = null;
    for (const it of state.pack.items) {
      for (const trig of it.triggers || []) {
        const t = String(trig || "").trim().toLowerCase();
        if (!t) continue;
        const idx = norm.lastIndexOf(t);
        if (idx >= 0) {
          const endPos = idx + t.length;
          if (!best || endPos > best.endPos || (endPos === best.endPos && t.length > best.trigger.length)) {
            best = { item: it, trigger: trig, endPos };
          }
        }
      }
    }
    return best;
  }

  function runTriggerSimulation() {
    const text = $("psSimInput").value;
    const match = findMatchingItem(text);
    if (!match) {
      state.simMatch = null;
      $("psSimIdle").hidden = false;
      $("psSimIdle").textContent = "未比對到任何觸發詞（可新增或確認目前圖包的觸發關鍵詞）";
      $("psSimActive").hidden = true;
      return;
    }
    state.simMatch = match.item;
    state.simFrameIdx = 0;
    state.simLastMs = performance.now();
    state.simUntilMs = state.simLastMs + (match.item.duration_ms || 2200);
    $("psSimIdle").hidden = true;
    $("psSimActive").hidden = false;
    $("psSimMatchName").textContent = match.item.name;
    $("psSimMatchTrigger").textContent = `命中「${match.trigger}」· ${(match.item.duration_ms / 1000).toFixed(1)}s`;
    renderMatrix($("psSimCanvas"), match.item.frames[0], match.item.cols, match.item.rows, state.skin, match.item.pixel_style, { pad: 3 });
  }

  // ---- Animation Loop ----
  function tick(now) {
    const it = currentItem();
    if (state.playing && it && it.frames.length > 0) {
      const interval = 1000 / Math.max(1, it.fps || 4);
      if (now - state.lastAnimMs >= interval) {
        state.lastAnimMs = now;
        if (it.loop !== false) {
          state.animFrameIdx = (state.animFrameIdx + 1) % it.frames.length;
        } else {
          state.animFrameIdx = Math.min(state.animFrameIdx + 1, it.frames.length - 1);
        }
        renderPreviewFrame();
      }
    }

    if (state.simMatch) {
      if (now >= state.simUntilMs) {
        state.simMatch = null;
        $("psSimActive").hidden = true;
        $("psSimIdle").hidden = false;
        $("psSimIdle").textContent = "動畫已自動淡出 · 可再次輸入文字測試觸發";
      } else {
        const simIt = state.simMatch;
        const simInterval = 1000 / Math.max(1, simIt.fps || 4);
        if (now - state.simLastMs >= simInterval) {
          state.simLastMs = now;
          state.simFrameIdx = (state.simFrameIdx + 1) % simIt.frames.length;
          renderMatrix($("psSimCanvas"), simIt.frames[state.simFrameIdx], simIt.cols, simIt.rows, state.skin, simIt.pixel_style, { pad: 3 });
        }
      }
    }
    requestAnimationFrame(tick);
  }

  function updateClock() {
    const d = new Date();
    const hh = String(d.getHours()).padStart(2, "0");
    const mm = String(d.getMinutes()).padStart(2, "0");
    $("psLcdClock").textContent = `${hh}:${mm}`;
  }

  // ---- Wire Controls ----
  function bindEvents() {
    setupCanvasEvents();

    // Theme
    $("psThemeBtn").addEventListener("click", () => {
      const dark = document.documentElement.getAttribute("data-theme") === "dark";
      document.documentElement.setAttribute("data-theme", dark ? "light" : "dark");
      $("psThemeBtn").textContent = dark ? "切換深色" : "切換淺色";
    });

    // Tools
    document.querySelectorAll("[data-tool]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.tool = btn.getAttribute("data-tool");
        document.querySelectorAll("[data-tool]").forEach((b) => b.classList.toggle("active", b === btn));
      });
    });
    $("psUndoBtn").addEventListener("click", applyUndo);
    $("psOnionBtn").addEventListener("click", () => {
      state.onionSkin = !state.onionSkin;
      $("psOnionBtn").classList.toggle("active", state.onionSkin);
      renderEditCanvas();
    });
    window.addEventListener("keydown", (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "z") {
        if (document.activeElement && ["INPUT", "TEXTAREA"].includes(document.activeElement.tagName)) return;
        e.preventDefault();
        applyUndo();
      }
    });

    $("psShiftUp").addEventListener("click", () => transformCurrentFrame((f, c, r) => shiftFrame(f, c, r, 0, -1), "已上移 1 格"));
    $("psShiftDown").addEventListener("click", () => transformCurrentFrame((f, c, r) => shiftFrame(f, c, r, 0, 1), "已下移 1 格"));
    $("psShiftLeft").addEventListener("click", () => transformCurrentFrame((f, c, r) => shiftFrame(f, c, r, -1, 0), "已左移 1 格"));
    $("psShiftRight").addEventListener("click", () => transformCurrentFrame((f, c, r) => shiftFrame(f, c, r, 1, 0), "已右移 1 格"));
    $("psFlipH").addEventListener("click", () => transformCurrentFrame((f) => f.map((row) => row.split("").reverse().join("")), "已水平鏡像"));
    $("psFlipV").addEventListener("click", () => transformCurrentFrame((f) => [...f].reverse(), "已垂直鏡像"));
    $("psInvertBtn").addEventListener("click", () => transformCurrentFrame((f) => f.map((row) => row.replace(/[.#]/g, (ch) => (ch === "#" ? "." : "#"))), "已反轉黑白像素"));
    $("psClearFrameBtn").addEventListener("click", () => transformCurrentFrame((_, c, r) => makeBlankFrame(c, r), "已清空目前影格"));

    // Frames
    $("psAddFrameBtn").addEventListener("click", () => {
      const it = currentItem();
      if (it.frames.length >= LIMITS.MAX_FRAMES) {
        setStatus(`單一圖案最多 ${LIMITS.MAX_FRAMES} 個影格。`, true);
        return;
      }
      pushUndo();
      it.frames.splice(state.selectedFrameIdx + 1, 0, makeBlankFrame(it.cols, it.rows));
      state.selectedFrameIdx += 1;
      renderAll();
      setStatus("已新增空白影格。");
    });
    $("psDupFrameBtn").addEventListener("click", () => {
      const it = currentItem();
      if (it.frames.length >= LIMITS.MAX_FRAMES) {
        setStatus(`單一圖案最多 ${LIMITS.MAX_FRAMES} 個影格。`, true);
        return;
      }
      pushUndo();
      it.frames.splice(state.selectedFrameIdx + 1, 0, [...currentFrame()]);
      state.selectedFrameIdx += 1;
      renderAll();
      setStatus("已複製目前影格。");
    });
    $("psMoveFrameLeftBtn").addEventListener("click", () => {
      if (state.selectedFrameIdx <= 0) return;
      const it = currentItem();
      pushUndo();
      const [f] = it.frames.splice(state.selectedFrameIdx, 1);
      state.selectedFrameIdx -= 1;
      it.frames.splice(state.selectedFrameIdx, 0, f);
      renderAll();
    });
    $("psMoveFrameRightBtn").addEventListener("click", () => {
      const it = currentItem();
      if (state.selectedFrameIdx >= it.frames.length - 1) return;
      pushUndo();
      const [f] = it.frames.splice(state.selectedFrameIdx, 1);
      state.selectedFrameIdx += 1;
      it.frames.splice(state.selectedFrameIdx, 0, f);
      renderAll();
    });
    $("psDelFrameBtn").addEventListener("click", () => {
      const it = currentItem();
      if (it.frames.length <= 1) {
        setStatus("至少需要保留 1 個影格。", true);
        return;
      }
      pushUndo();
      it.frames.splice(state.selectedFrameIdx, 1);
      state.selectedFrameIdx = Math.min(state.selectedFrameIdx, it.frames.length - 1);
      renderAll();
      setStatus("已刪除影格。");
    });

    // Items
    $("psAddItemBtn").addEventListener("click", () => {
      if (state.pack.items.length >= LIMITS.MAX_ITEMS) {
        setStatus(`單一圖包最多 ${LIMITS.MAX_ITEMS} 組圖案。`, true);
        return;
      }
      const n = state.pack.items.length + 1;
      const cols = state.pack.default_grid?.cols || 11;
      const rows = state.pack.default_grid?.rows || 7;
      state.pack.items.push({
        id: `custom_${n}`,
        name: `自訂圖案 ${n}`,
        category: "custom",
        triggers: [`彩蛋${n}`],
        cols,
        rows,
        fps: 4,
        duration_ms: 2200,
        loop: true,
        pixel_style: "lcd_square",
        frames: [makeBlankFrame(cols, rows)],
      });
      state.selectedItemIdx = state.pack.items.length - 1;
      state.selectedFrameIdx = 0;
      renderAll();
      setStatus(`已新增「自訂圖案 ${n}」。`);
    });
    $("psDupItemBtn").addEventListener("click", () => {
      if (state.pack.items.length >= LIMITS.MAX_ITEMS) return;
      const copy = deepClone(currentItem());
      copy.id = `${copy.id}_copy`.slice(0, 48);
      copy.name = `${copy.name} 複本`.slice(0, 48);
      state.pack.items.splice(state.selectedItemIdx + 1, 0, copy);
      state.selectedItemIdx += 1;
      state.selectedFrameIdx = 0;
      renderAll();
      setStatus(`已複製為「${copy.name}」。`);
    });
    $("psDelItemBtn").addEventListener("click", () => {
      if (state.pack.items.length <= 1) {
        setStatus("圖包至少需保留 1 組圖案。", true);
        return;
      }
      const removed = state.pack.items.splice(state.selectedItemIdx, 1)[0];
      state.selectedItemIdx = Math.min(state.selectedItemIdx, state.pack.items.length - 1);
      state.selectedFrameIdx = 0;
      renderAll();
      setStatus(`已刪除「${removed.name}」。`);
    });
    $("psResetPackBtn").addEventListener("click", () => {
      state.pack = deepClone(STARTER_PACK);
      state.selectedItemIdx = 0;
      state.selectedFrameIdx = 0;
      state.undoStack = [];
      syncPackMetaInputs();
      renderAll();
      setStatus("已重設為預設 6 款點陣動畫（小馬、台灣、聖誕樹、小鴨、機車、薩爾達）。");
    });

    // Pack meta inputs
    const bindPackField = (elId, key) => {
      $(elId).addEventListener("input", () => {
        state.pack[key] = $(elId).value.trim();
        renderValidation();
      });
    };
    bindPackField("psPackId", "pack_id");
    bindPackField("psPackVer", "version");
    bindPackField("psPackTitle", "title");
    bindPackField("psPackAuthor", "author");
    bindPackField("psPackLicense", "license");
    bindPackField("psPackDesc", "description");

    // Item property inputs
    $("psItemId").addEventListener("input", () => {
      currentItem().id = $("psItemId").value.trim().toLowerCase();
      renderPreviewFrame();
      renderValidation();
    });
    $("psItemName").addEventListener("input", () => {
      currentItem().name = $("psItemName").value;
      $("psEditorTitle").textContent = currentItem().name || currentItem().id;
      renderItemList();
      renderValidation();
    });
    $("psItemName").addEventListener("change", () => {
      const trimmed = $("psItemName").value.trim();
      $("psItemName").value = trimmed;
      currentItem().name = trimmed;
      $("psEditorTitle").textContent = trimmed || currentItem().id;
      renderItemList();
      renderValidation();
    });
    $("psItemCategory").addEventListener("change", () => {
      currentItem().category = $("psItemCategory").value;
      renderValidation();
    });
    $("psItemTriggers").addEventListener("input", () => {
      const tokens = $("psItemTriggers").value
        .split(/[,，、\n]+/)
        .map((s) => s.trim())
        .filter((s) => s.length > 0 && s.length <= LIMITS.MAX_TRIGGER_LEN);
      currentItem().triggers = Array.from(new Set(tokens)).slice(0, LIMITS.MAX_TRIGGERS);
      renderItemList();
      renderValidation();
    });

    const applyResize = (newCols, newRows) => {
      const it = currentItem();
      const c = clampInt(newCols, LIMITS.MIN_COLS, LIMITS.MAX_COLS, it.cols);
      const r = clampInt(newRows, LIMITS.MIN_ROWS, LIMITS.MAX_ROWS, it.rows);
      if (c === it.cols && r === it.rows) return;
      pushUndo();
      it.cols = c;
      it.rows = r;
      it.frames = it.frames.map((f) => resizeFrame(f, c, r));
      renderAll();
      setStatus(`已調整畫布為 ${c} × ${r}（原像素已置中保留）。`);
    };
    $("psItemCols").addEventListener("change", () => applyResize($("psItemCols").value, currentItem().rows));
    $("psItemRows").addEventListener("change", () => applyResize(currentItem().cols, $("psItemRows").value));
    document.querySelectorAll("[data-grid]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const [c, r] = btn.getAttribute("data-grid").split("x");
        applyResize(c, r);
      });
    });

    $("psItemFps").addEventListener("change", () => {
      currentItem().fps = clampInt($("psItemFps").value, LIMITS.MIN_FPS, LIMITS.MAX_FPS, 4);
      syncItemInputs();
      renderValidation();
    });
    $("psItemDur").addEventListener("change", () => {
      currentItem().duration_ms = clampInt($("psItemDur").value, LIMITS.MIN_DUR, LIMITS.MAX_DUR, 2200);
      syncItemInputs();
      renderValidation();
    });
    $("psItemStyle").addEventListener("change", () => {
      currentItem().pixel_style = $("psItemStyle").value;
      renderAll();
    });
    $("psItemLoop").addEventListener("change", () => {
      currentItem().loop = $("psItemLoop").checked;
      state.animFrameIdx = 0;
      renderValidation();
    });

    // Skins & Play
    document.querySelectorAll("[data-skin]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.skin = btn.getAttribute("data-skin");
        document.querySelectorAll("[data-skin]").forEach((b) => b.classList.toggle("active", b === btn));
        const bezel = $("psLcdBezel");
        bezel.className = `ps-lcd-bezel skin-${state.skin}`;
        renderEditCanvas();
        renderFrameStrip();
        renderPreviewFrame();
      });
    });
    $("psPlayBtn").addEventListener("click", () => {
      state.playing = !state.playing;
      $("psPlayBtn").textContent = state.playing ? "暫停動畫" : "播放動畫";
      renderPreviewFrame();
    });

    // Simulator
    $("psSimTriggerBtn").addEventListener("click", runTriggerSimulation);
    $("psSimInput").addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        runTriggerSimulation();
      }
    });

    // Export / Copy / Import
    $("psExportBtn").addEventListener("click", () => {
      const res = validatePack(state.pack);
      if (!res.ok) {
        setStatus(`無法匯出，請先修正格式錯誤：${res.errors[0]}`, true);
        return;
      }
      const blob = new Blob([res.jsonText], { type: "application/json;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `${state.pack.pack_id}-v${state.pack.version}.kwpixel.json`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      setStatus(`已匯出 ${a.download}（${(res.bytes / 1024).toFixed(2)} KB）`);
    });

    $("psCopyJsonBtn").addEventListener("click", async () => {
      const res = validatePack(state.pack);
      if (!res.ok) {
        setStatus(`格式尚有錯誤：${res.errors[0]}`, true);
        return;
      }
      try {
        await navigator.clipboard.writeText(res.jsonText);
        setStatus(`已複製 kw-pixel-v1 JSON（${(res.bytes / 1024).toFixed(2)} KB）。`);
      } catch {
        setStatus("瀏覽器拒絕剪貼簿存取，請改按「匯出 .kwpixel.json」。", true);
      }
    });

    let lastUploadedEntry = null;
    $("psPushR2Btn")?.addEventListener("click", async () => {
      const res = validatePack(state.pack);
      if (!res.ok) {
        setStatus(`無法推送，請先修正格式錯誤：${res.errors[0]}`, true);
        return;
      }
      setStatus("正在上傳至後台 R2（僅開啟像素白板的開發者模式裝置會收到推播）…");
      try {
        const resp = await fetch("/api/admin/pixel-pack", {
          method: "POST",
          headers: { "content-type": "application/json;charset=utf-8" },
          credentials: "same-origin",
          body: res.jsonText,
        });
        const data = await resp.json().catch(() => ({}));
        if (!resp.ok || !data.ok) throw new Error(data.error || `HTTP ${resp.status}`);
        lastUploadedEntry = data.manifest_entry || data;
        const sendBtn = $("psSendManifestBtn");
        if (sendBtn) sendBtn.hidden = false;
        setStatus(`已上傳至 R2：${data.pack_id} v${data.version}（SHA-512 前綴 ${String(data.sha512 || "").slice(0, 12)}…）· 點「帶入推播草稿 →」即可產出待雙簽 Manifest！`);
        refreshR2PacksList();
      } catch (err) {
        setStatus(`上傳 R2 失敗（本機檔案預覽無法呼叫後台 API，請部署後從後台操作）：${err.message}`, true);
      }
    });

    $("psSendManifestBtn")?.addEventListener("click", () => {
      if (!lastUploadedEntry) return;
      try {
        localStorage.setItem("kw_pending_pixel_manifest_entry", JSON.stringify(lastUploadedEntry));
        window.location.href = "/?tab=manifest";
      } catch {
        setStatus("無法寫入瀏覽器暫存，請手動複製網址至後台 Manifest 分頁。", true);
      }
    });

    $("psImportBtn").addEventListener("click", () => $("psImportInput").click());
    $("psImportInput").addEventListener("change", async (e) => {
      const file = e.target.files && e.target.files[0];
      e.target.value = "";
      if (!file) return;
      if (file.size > LIMITS.MAX_BYTES) {
        setStatus("匯入失敗：檔案超過 256 KB 安全上限。", true);
        return;
      }
      try {
        const text = await file.text();
        const parsed = JSON.parse(text);
        const res = validatePack(parsed);
        if (!res.ok) {
          setStatus(`匯入拒收（格式不符 kw-pixel-v1）：${res.errors[0]}`, true);
          return;
        }
        state.pack = parsed;
        state.selectedItemIdx = 0;
        state.selectedFrameIdx = 0;
        state.undoStack = [];
        syncPackMetaInputs();
        renderAll();
        setStatus(`已成功匯入「${parsed.title}」（${parsed.items.length} 組圖案）。`);
      } catch (err) {
        setStatus(`匯入失敗：JSON 解析錯誤（${err.message}）`, true);
      }
    });
  }

  async function refreshR2PacksList() {
    if (!location.protocol.startsWith("http")) return;
    const listEl = $("psR2List");
    const countEl = $("psR2Count");
    if (!listEl || !countEl) return;
    try {
      const resp = await fetch("/api/admin/pixel-packs", { credentials: "same-origin" });
      if (!resp.ok) return;
      const data = await resp.json().catch(() => ({ packs: [] }));
      const packs = Array.isArray(data.packs) ? data.packs : [];
      countEl.textContent = String(packs.length);
      if (packs.length === 0) {
        listEl.textContent = "目前 R2 尚無已上傳的像素圖包。";
        return;
      }
      listEl.innerHTML = "";
      for (const p of packs) {
        const row = document.createElement("div");
        row.style.marginBottom = "4px";
        row.textContent = `${p.title || p.pack_id} (${p.pack_id} v${p.version} · ${p.size_bytes} B)`;
        listEl.appendChild(row);
      }
    } catch {}
  }

  // ---- Init ----
  syncPackMetaInputs();
  bindEvents();
  renderAll();
  refreshR2PacksList();
  updateClock();
  setInterval(updateClock, 15000);
  requestAnimationFrame(tick);
})();
