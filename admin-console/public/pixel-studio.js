/**
 * Keyboard-Wander Pixel Art Studio (kw-pixel-v1)
 * Zero external dependencies, strict CSP safe, reusable across Admin Console & future public DIY page.
 */
(() => {
  "use strict";

  const LIMITS = {
    SCHEMA: "kw-pixel-v1",
    MAX_BYTES: 1048576,
    MAX_ITEMS: 200,
    MIN_COLS: 3,
    MAX_COLS: 96,
    MIN_ROWS: 3,
    MAX_ROWS: 96,
    MAX_FRAME_CELLS: 4096,
    MAX_FRAMES: 16,
    MIN_FPS: 1,
    MAX_FPS: 12,
    MIN_DUR: 600,
    MAX_DUR: 60000,
    MIN_CAM_KF: 2,
    MAX_CAM_KF: 12,
    MIN_CAM_ZOOM: 1.0,
    MAX_CAM_ZOOM: 8.0,
    MAX_TRIGGERS: 16,
    MAX_TRIGGER_LEN: 16,
    MAX_PALETTE_COLORS: 64,
  };

  const PALETTE_SYM_RE = /^[A-Za-z0-9!@$%^&*+=?_~-]$/;
  const SYMBOL_POOL = "RGBYCPOWKM1234567890AaBbDdEeFfHhIiJjLlNnQqSsTtUuVvXxZz!@$%^&*+=?_~-";
  const QUICK_256_PRESETS = [
    { idx: -1,  label: "# 主題單色" },
    { idx: 196, label: "紅 196" },
    { idx: 211, label: "粉 211" },
    { idx: 208, label: "橘 208" },
    { idx: 226, label: "黃 226" },
    { idx: 46,  label: "亮綠 46" },
    { idx: 35,  label: "翠綠 35" },
    { idx: 51,  label: "青 51" },
    { idx: 39,  label: "天藍 39" },
    { idx: 27,  label: "寶藍 27" },
    { idx: 135, label: "紫 135" },
    { idx: 130, label: "棕 130" },
    { idx: 231, label: "白 231" },
    { idx: 16,  label: "黑 16" },
  ];

  // Standard xterm-256 basic color code table (0..255) — exact parity with Android PixelColor256.kt
  const XTERM_256_HEX = (() => {
    const ansi16 = [
      "#000000", "#800000", "#008000", "#808000",
      "#000080", "#800080", "#008080", "#c0c0c0",
      "#808080", "#ff0000", "#00ff00", "#ffff00",
      "#0000ff", "#ff00ff", "#00ffff", "#ffffff",
    ];
    const cube = [0, 95, 135, 175, 215, 255];
    const hex2 = (v) => v.toString(16).padStart(2, "0");
    const out = new Array(256);
    for (let i = 0; i < 256; i++) {
      if (i < 16) {
        out[i] = ansi16[i];
      } else if (i < 232) {
        const n = i - 16;
        const r = cube[Math.floor(n / 36)];
        const g = cube[Math.floor((n % 36) / 6)];
        const b = cube[n % 6];
        out[i] = `#${hex2(r)}${hex2(g)}${hex2(b)}`;
      } else {
        const v = 8 + (i - 232) * 10;
        out[i] = `#${hex2(v)}${hex2(v)}${hex2(v)}`;
      }
    }
    return out;
  })();

  function colorHexFor256(idx) {
    const c = Math.max(0, Math.min(255, Math.round(Number(idx) || 0)));
    return XTERM_256_HEX[c];
  }

  function resolvePixelColor(ch, palette, skin) {
    if (!ch || ch === ".") return null;
    if (ch === "#") return skin.on;
    if (palette && Object.prototype.hasOwnProperty.call(palette, ch)) {
      return colorHexFor256(palette[ch]);
    }
    return skin.on;
  }

  function preferredSymbolFor256(idx) {
    const map = { 196: "R", 9: "R", 211: "P", 208: "O", 226: "Y", 11: "Y", 46: "G", 35: "g", 51: "C", 39: "B", 27: "b", 135: "V", 130: "N", 231: "W", 15: "W", 16: "K", 0: "K" };
    return map[idx] || null;
  }

  function ensureSymbolForColor(item, colorIdx) {
    if (colorIdx < 0) return "#";
    const pal = item.palette || (item.palette = {});
    for (const [sym, idx] of Object.entries(pal)) {
      if (idx === colorIdx) return sym;
    }
    if (Object.keys(pal).length >= LIMITS.MAX_PALETTE_COLORS) {
      return null;
    }
    const pref = preferredSymbolFor256(colorIdx);
    if (pref && !Object.prototype.hasOwnProperty.call(pal, pref)) {
      pal[pref] = colorIdx;
      return pref;
    }
    for (const ch of SYMBOL_POOL) {
      if (!Object.prototype.hasOwnProperty.call(pal, ch)) {
        pal[ch] = colorIdx;
        return ch;
      }
    }
    return null;
  }

  function pruneUnusedPalette(item) {
    if (!item || !item.palette) return 0;
    const used = new Set();
    const scanFrames = (frames) => {
      for (const f of frames || []) {
        for (const row of f || []) {
          for (let i = 0; i < row.length; i++) {
            const ch = row[i];
            if (ch !== "." && ch !== "#") used.add(ch);
          }
        }
      }
    };
    scanFrames(item.frames);
    if (item.en_variant) scanFrames(item.en_variant.frames);
    let removed = 0;
    for (const sym of Object.keys(item.palette)) {
      if (!used.has(sym)) {
        delete item.palette[sym];
        removed++;
      }
    }
    if (Object.keys(item.palette).length === 0) {
      delete item.palette;
    }
    return removed;
  }

  const SKINS = {
    casio: { bg: "#c5d3b7", on: "#19241a", off: "rgba(25, 36, 26, 0.11)", onion: "rgba(25, 36, 26, 0.28)", grid: "rgba(25, 36, 26, 0.14)", beam: "#f4fbe8", glow: "rgba(180, 232, 160, 0.55)" },
    mint:  { bg: "#e8f5f2", on: "#0f5c54", off: "rgba(15, 92, 84, 0.09)", onion: "rgba(15, 92, 84, 0.25)", grid: "rgba(15, 92, 84, 0.14)", beam: "#ffffff", glow: "rgba(20, 184, 166, 0.55)" },
    teal:  { bg: "#102026", on: "#5eead4", off: "rgba(94, 234, 212, 0.08)", onion: "rgba(94, 234, 212, 0.25)", grid: "rgba(94, 234, 212, 0.13)", beam: "#d8fff8", glow: "rgba(94, 234, 212, 0.60)" },
    mono:  { bg: "#f8fafc", on: "#0f172a", off: "rgba(15, 23, 42, 0.08)", onion: "rgba(15, 23, 42, 0.24)", grid: "rgba(15, 23, 42, 0.13)", beam: "#ffffff", glow: "rgba(148, 163, 184, 0.55)" },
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
        const ch = frame[r][c];
        out[nr][nc] = ch && ch !== "." ? ch : ".";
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
    const allowedItemKeys = new Set(["id", "name", "category", "triggers", "cols", "rows", "fps", "duration_ms", "loop", "pixel_style", "palette", "frames", "camera", "en_variant"]);
    const allowedCameraKeys = new Set(["loop", "keyframes"]);
    const allowedCameraKfKeys = new Set(["at_ms", "cx", "cy", "zoom"]);
    const allowedVariantKeys = new Set(["cols", "rows", "frames"]);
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
        if (Number.isInteger(pack.default_grid.cols) && Number.isInteger(pack.default_grid.rows) && pack.default_grid.cols * pack.default_grid.rows > LIMITS.MAX_FRAME_CELLS) {
          errors.push(`default_grid 總格數超過上限 ${LIMITS.MAX_FRAME_CELLS}`);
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
        if (Number.isInteger(cols) && Number.isInteger(rows) && cols * rows > LIMITS.MAX_FRAME_CELLS) {
          errors.push(`${pfx} 總格數 ${cols * rows} 超過上限 ${LIMITS.MAX_FRAME_CELLS}`);
        }
        const paletteKeys = new Set();
        if (it.palette !== undefined) {
          if (!it.palette || typeof it.palette !== "object" || Array.isArray(it.palette)) {
            errors.push(`${pfx} palette 必須為物件`);
          } else {
            const entries = Object.entries(it.palette);
            if (entries.length === 0 || entries.length > LIMITS.MAX_PALETTE_COLORS) {
              errors.push(`${pfx} palette 色數須為 1..${LIMITS.MAX_PALETTE_COLORS}（單色請省略 palette）`);
            }
            for (const [sym, colorIdx] of entries) {
              if (!PALETTE_SYM_RE.test(sym)) {
                errors.push(`${pfx} palette 符號「${sym}」無效（須為單一 ASCII 符號且不可為 . 或 #）`);
                break;
              }
              if (!Number.isInteger(colorIdx) || colorIdx < 0 || colorIdx > 255) {
                errors.push(`${pfx} palette['${sym}'] 須為 0..255 整數色碼`);
                break;
              }
              paletteKeys.add(sym);
            }
          }
        }
        const isRowCharsValid = (rowStr) => {
          for (let ci = 0; ci < rowStr.length; ci++) {
            const ch = rowStr[ci];
            if (ch !== "." && ch !== "#" && !paletteKeys.has(ch)) return false;
          }
          return true;
        };
        if (!Array.isArray(it.frames) || it.frames.length === 0 || it.frames.length > LIMITS.MAX_FRAMES) {
          errors.push(`${pfx} frames 須為 1..${LIMITS.MAX_FRAMES} 格`);
        } else {
          it.frames.forEach((f, fIdx) => {
            if (!Array.isArray(f) || f.length !== rows) {
              errors.push(`${pfx} 影格 ${fIdx + 1} 列數須為 ${rows}`);
              return;
            }
            for (let r = 0; r < f.length; r++) {
              if (typeof f[r] !== "string" || f[r].length !== cols || !isRowCharsValid(f[r])) {
                errors.push(`${pfx} 影格 ${fIdx + 1} 第 ${r + 1} 列含未定義像素符號或長度錯誤`);
                break;
              }
            }
          });
        }
        if (it.camera !== undefined) {
          const cam = it.camera;
          if (!cam || typeof cam !== "object" || Array.isArray(cam)) {
            errors.push(`${pfx} camera 必須為物件`);
          } else {
            for (const k of Object.keys(cam)) {
              if (!allowedCameraKeys.has(k)) errors.push(`${pfx} camera 含未允許欄位「${k}」`);
            }
            if (cam.loop !== undefined && typeof cam.loop !== "boolean") {
              errors.push(`${pfx} camera.loop 須為布林值`);
            }
            if (!Array.isArray(cam.keyframes) || cam.keyframes.length < LIMITS.MIN_CAM_KF || cam.keyframes.length > LIMITS.MAX_CAM_KF) {
              errors.push(`${pfx} camera.keyframes 須為 ${LIMITS.MIN_CAM_KF}..${LIMITS.MAX_CAM_KF} 個關鍵影格`);
            } else {
              let prevAt = -1;
              for (let ki = 0; ki < cam.keyframes.length; ki++) {
                const kf = cam.keyframes[ki];
                if (!kf || typeof kf !== "object" || Array.isArray(kf)) {
                  errors.push(`${pfx} camera.keyframes[${ki}] 須為物件`);
                  break;
                }
                for (const k of Object.keys(kf)) {
                  if (!allowedCameraKfKeys.has(k)) errors.push(`${pfx} camera.keyframes[${ki}] 含未允許欄位「${k}」`);
                }
                if (!Number.isInteger(kf.at_ms) || kf.at_ms < 0 || kf.at_ms > LIMITS.MAX_DUR || kf.at_ms < prevAt) {
                  errors.push(`${pfx} camera.keyframes[${ki}].at_ms 須遞增且介於 0..${LIMITS.MAX_DUR}`);
                  break;
                }
                if (
                  typeof kf.cx !== "number" || !Number.isFinite(kf.cx) || kf.cx < 0 || kf.cx > 1 ||
                  typeof kf.cy !== "number" || !Number.isFinite(kf.cy) || kf.cy < 0 || kf.cy > 1 ||
                  typeof kf.zoom !== "number" || !Number.isFinite(kf.zoom) || kf.zoom < LIMITS.MIN_CAM_ZOOM || kf.zoom > LIMITS.MAX_CAM_ZOOM
                ) {
                  errors.push(`${pfx} camera.keyframes[${ki}] 座標須為 0..1、倍率須為 1..8`);
                  break;
                }
                prevAt = kf.at_ms;
              }
            }
          }
        }
        if (it.en_variant !== undefined) {
          const ev = it.en_variant;
          if (!ev || typeof ev !== "object" || Array.isArray(ev)) {
            errors.push(`${pfx} en_variant 必須為物件`);
          } else {
            for (const k of Object.keys(ev)) {
              if (!allowedVariantKeys.has(k)) errors.push(`${pfx} en_variant 含未允許欄位「${k}」`);
            }
            if (!Number.isInteger(ev.cols) || ev.cols < LIMITS.MIN_COLS || ev.cols > LIMITS.MAX_COLS) {
              errors.push(`${pfx} en_variant.cols 須介於 ${LIMITS.MIN_COLS}..${LIMITS.MAX_COLS}`);
            }
            if (!Number.isInteger(ev.rows) || ev.rows < LIMITS.MIN_ROWS || ev.rows > LIMITS.MAX_ROWS) {
              errors.push(`${pfx} en_variant.rows 須介於 ${LIMITS.MIN_ROWS}..${LIMITS.MAX_ROWS}`);
            }
            if (Number.isInteger(ev.cols) && Number.isInteger(ev.rows) && ev.cols * ev.rows > LIMITS.MAX_FRAME_CELLS) {
              errors.push(`${pfx} en_variant 總格數 ${ev.cols * ev.rows} 超過上限 ${LIMITS.MAX_FRAME_CELLS}`);
            }
            if (!Array.isArray(ev.frames) || ev.frames.length === 0 || ev.frames.length > LIMITS.MAX_FRAMES) {
              errors.push(`${pfx} en_variant.frames 須為 1..${LIMITS.MAX_FRAMES} 格`);
            } else {
              ev.frames.forEach((f, fIdx) => {
                if (!Array.isArray(f) || f.length !== ev.rows) {
                  errors.push(`${pfx} 英文版影格 ${fIdx + 1} 列數須為 ${ev.rows}`);
                  return;
                }
                for (let r = 0; r < f.length; r++) {
                  if (typeof f[r] !== "string" || f[r].length !== ev.cols || !isRowCharsValid(f[r])) {
                    errors.push(`${pfx} 英文版影格 ${fIdx + 1} 第 ${r + 1} 列含未定義像素符號或長度錯誤`);
                    break;
                  }
                }
              });
            }
          }
        }
      });
    }
    const jsonText = JSON.stringify(pack);
    const bytes = new TextEncoder().encode(jsonText).length;
    if (bytes > LIMITS.MAX_BYTES) {
      errors.push(`檔案大小 ${(bytes / 1024).toFixed(1)} KB 超過上限 1 MB`);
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
    const palette = options.palette || null;

    for (let r = 0; r < rows; r++) {
      const rowStr = frame[r] || "";
      const onionRow = onionFrame ? (onionFrame[r] || "") : "";
      for (let c = 0; c < cols; c++) {
        const ch = rowStr[c] || ".";
        const pxColor = resolvePixelColor(ch, palette, skin);
        const onion = !pxColor && onionRow[c] && onionRow[c] !== ".";
        const x = padX + c * cell + Math.floor(gap / 2);
        const y = padY + r * cell + Math.floor(gap / 2);

        ctx.fillStyle = pxColor || (onion ? skin.onion : skin.off);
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

    if (options.showGrid && cell >= 8) {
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

    if (options.cameraOverlay && cell > 0) {
      const ov = options.cameraOverlay;
      const spaceAspect = ov.spaceAspect || 2.33;
      const baseCell = Math.min(spaceAspect / cols, 1 / rows);
      const viewCell = baseCell * Math.max(1, Math.min(8, ov.zoom));
      const visCols = Math.min(cols, spaceAspect / viewCell);
      const visRows = Math.min(rows, 1 / viewCell);
      const leftC = Math.max(0, Math.min(cols - visCols, ov.cx * cols - visCols / 2));
      const topR = Math.max(0, Math.min(rows - visRows, ov.cy * rows - visRows / 2));
      const rx = padX + leftC * cell;
      const ry = padY + topR * cell;
      const rw = visCols * cell;
      const rh = visRows * cell;
      ctx.save();
      ctx.strokeStyle = "#e11d48";
      ctx.lineWidth = 2;
      ctx.setLineDash([5, 3]);
      ctx.strokeRect(rx + 1, ry + 1, Math.max(4, rw - 2), Math.max(4, rh - 2));
      ctx.fillStyle = "rgba(225, 29, 72, 0.10)";
      ctx.fillRect(rx + 1, ry + 1, Math.max(4, rw - 2), Math.max(4, rh - 2));
      ctx.restore();
    }

    return { padX, padY, cell };
  }

  function easeInOutCubic(t) {
    const c = Math.max(0, Math.min(1, t));
    return c < 0.5 ? 4 * c * c * c : 1 - Math.pow(-2 * c + 2, 3) / 2;
  }

  function evaluateCameraPose(camera, elapsedMs) {
    if (!camera || !Array.isArray(camera.keyframes) || camera.keyframes.length === 0) {
      return { cx: 0.5, cy: 0.5, zoom: 1 };
    }
    const kfs = camera.keyframes;
    if (kfs.length === 1) return { cx: kfs[0].cx, cy: kfs[0].cy, zoom: kfs[0].zoom };
    const total = kfs[kfs.length - 1].at_ms;
    const t = total <= 0 ? 0 : (camera.loop ? Math.max(0, elapsedMs) % total : Math.max(0, Math.min(total, elapsedMs)));
    if (t <= kfs[0].at_ms) return { cx: kfs[0].cx, cy: kfs[0].cy, zoom: kfs[0].zoom };
    for (let i = 1; i < kfs.length; i++) {
      const k0 = kfs[i - 1];
      const k1 = kfs[i];
      if (t <= k1.at_ms) {
        const span = Math.max(1, k1.at_ms - k0.at_ms);
        const e = easeInOutCubic((t - k0.at_ms) / span);
        return {
          cx: k0.cx + (k1.cx - k0.cx) * e,
          cy: k0.cy + (k1.cy - k0.cy) * e,
          zoom: k0.zoom + (k1.zoom - k0.zoom) * e,
        };
      }
    }
    const last = kfs[kfs.length - 1];
    return { cx: last.cx, cy: last.cy, zoom: last.zoom };
  }

  function easeOutCubic(t) {
    const c = Math.max(0, Math.min(1, t));
    const inv = 1 - c;
    return 1 - inv * inv * inv;
  }

  function easeInCubic(t) {
    const c = Math.max(0, Math.min(1, t));
    return c * c * c;
  }

  function computeCrtState(elapsedMs, totalMs) {
    const openDot = 45, openLine = 85, openExpand = 100;
    const closeLine = 100, closeShrink = 80, closeFade = 50;
    const fullOpen = openDot + openLine + openExpand;
    const fullClose = closeLine + closeShrink + closeFade;
    const scale = totalMs < fullOpen + fullClose + 80 ? totalMs / (fullOpen + fullClose + 80) : 1;
    const od = openDot * scale;
    const ol = openLine * scale;
    const oe = openExpand * scale;
    const cl = closeLine * scale;
    const cs = closeShrink * scale;
    const cf = closeFade * scale;
    const openEnd = od + ol + oe;
    const closeStart = Math.max(openEnd, totalMs - (cl + cs + cf));

    if (elapsedMs < od) {
      return { phase: "OPEN_DOT", p: elapsedMs / Math.max(1, od) };
    }
    if (elapsedMs < od + ol) {
      return { phase: "OPEN_LINE", p: (elapsedMs - od) / Math.max(1, ol) };
    }
    if (elapsedMs < openEnd) {
      return { phase: "OPEN_EXPAND", p: (elapsedMs - od - ol) / Math.max(1, oe) };
    }
    if (elapsedMs < closeStart) {
      return { phase: "STEADY", p: 1 };
    }
    const ce = elapsedMs - closeStart;
    if (ce < cl) {
      return { phase: "CLOSE_LINE", p: ce / Math.max(1, cl) };
    }
    if (ce < cl + cs) {
      return { phase: "CLOSE_DOT_SHRINK", p: (ce - cl) / Math.max(1, cs) };
    }
    return { phase: "CLOSE_DOT_FADE", p: Math.min(1, (ce - cl - cs) / Math.max(1, cf)) };
  }

  function renderSpaceLcd(canvas, frame, artCols, artRows, skinKey, pixelStyle, crtState = null, cameraPose = null, palette = null) {
    const ctx = canvas.getContext("2d");
    const skin = SKINS[skinKey] || SKINS.casio;
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    // Subtle dark bezel backdrop visible during CRT open/close transitions
    ctx.fillStyle = "#111816";
    ctx.fillRect(0, 0, w, h);

    ctx.save();
    ctx.beginPath();
    ctx.roundRect(1, 1, w - 2, h - 2, 2);
    ctx.clip();

    const innerX = 1;
    const innerY = 1;
    const innerW = w - 2;
    const innerH = h - 2;
    const cx = innerX + innerW / 2;
    const cy = innerY + innerH / 2;

    const drawFullMatrix = () => {
      ctx.fillStyle = skin.bg;
      ctx.fillRect(innerX, innerY, innerW, innerH);

      const baseCell = Math.min(innerW / Math.max(artCols, 1), innerH / Math.max(artRows, 1));
      if (baseCell <= 0) return;
      const hasCam = Boolean(cameraPose);
      const zoom = hasCam ? Math.max(1, Math.min(8, cameraPose.zoom || 1)) : 1;
      const cell = baseCell * zoom;
      const gap = Math.max(0.25, cell * 0.14);
      const drawSz = Math.max(0.65, cell - gap);
      const halfGap = gap / 2;
      const drawOffDots = cell >= 2.2;

      if (!hasCam) {
        // Wide scenes (artCols / artRows > 1.25) map edge-to-edge across the full Space LCD with
        // ZERO unreachable padding columns so col 0 always touches far-left and col artCols-1 far-right.
        // Square emblems (<= 1.25, e.g. 11x11 Taiwan) keep 1:1 square dots centered so they never pancake.
        const isWideScene = artCols * 4 > artRows * 5;
        if (isWideScene) {
          const cellX = innerW / Math.max(artCols, 1);
          const cellY = innerH / Math.max(artRows, 1);
          const gapX = Math.max(0.25, cellX * 0.14);
          const gapY = Math.max(0.25, cellY * 0.14);
          const drawW = Math.max(0.65, cellX - gapX);
          const drawH = Math.max(0.65, cellY - gapY);
          const halfGapX = gapX / 2;
          const halfGapY = gapY / 2;
          const drawOffWide = Math.min(cellX, cellY) >= 2.2;
          const dotRadius = Math.min(drawW, drawH) * 0.44;
          const roundRad = Math.max(1, Math.min(drawW, drawH) * 0.25);

          for (let r = 0; r < artRows; r++) {
            const rowStr = frame[r] || "";
            const y = innerY + r * cellY + halfGapY;
            for (let c = 0; c < artCols; c++) {
              const ch = rowStr[c] || ".";
              const pxColor = resolvePixelColor(ch, palette, skin);
              if (!pxColor && !drawOffWide) continue;
              const x = innerX + c * cellX + halfGapX;
              ctx.fillStyle = pxColor || skin.off;
              if (pixelStyle === "matrix_dot") {
                ctx.beginPath();
                ctx.arc(x + drawW / 2, y + drawH / 2, dotRadius, 0, Math.PI * 2);
                ctx.fill();
              } else if (pixelStyle === "lcd_round") {
                ctx.beginPath();
                ctx.roundRect(x, y, drawW, drawH, roundRad);
                ctx.fill();
              } else {
                ctx.fillRect(x, y, drawW, drawH);
              }
            }
          }
        } else {
          const totalCols = Math.max(artCols, Math.floor(innerW / cell));
          const totalRows = Math.max(artRows, Math.floor(innerH / cell));
          const startX = innerX + (innerW - totalCols * cell) / 2;
          const startY = innerY + (innerH - totalRows * cell) / 2;
          const artOffCol = Math.floor((totalCols - artCols) / 2);
          const artOffRow = Math.floor((totalRows - artRows) / 2);

          for (let r = 0; r < totalRows; r++) {
            const ar = r - artOffRow;
            const rowStr = (ar >= 0 && ar < artRows) ? (frame[ar] || "") : "";
            for (let c = 0; c < totalCols; c++) {
              const ac = c - artOffCol;
              const ch = (ac >= 0 && ac < artCols) ? (rowStr[ac] || ".") : ".";
              const pxColor = resolvePixelColor(ch, palette, skin);
              if (!pxColor && !drawOffDots) continue;
              const x = startX + c * cell + halfGap;
              const y = startY + r * cell + halfGap;
              ctx.fillStyle = pxColor || skin.off;
              if (pixelStyle === "matrix_dot") {
                ctx.beginPath();
                ctx.arc(x + drawSz / 2, y + drawSz / 2, drawSz * 0.44, 0, Math.PI * 2);
                ctx.fill();
              } else if (pixelStyle === "lcd_round") {
                ctx.beginPath();
                ctx.roundRect(x, y, drawSz, drawSz, Math.max(1, drawSz * 0.25));
                ctx.fill();
              } else {
                ctx.fillRect(x, y, drawSz, drawSz);
              }
            }
          }
        }
      } else {
        const artPixelW = artCols * cell;
        const artPixelH = artRows * cell;
        const rawOriginX = cx - (cameraPose.cx ?? 0.5) * artPixelW;
        const rawOriginY = cy - (cameraPose.cy ?? 0.5) * artPixelH;
        const originX = artPixelW <= innerW ? (cx - artPixelW / 2) : Math.max(innerX + innerW - artPixelW, Math.min(innerX, rawOriginX));
        const originY = artPixelH <= innerH ? (cy - artPixelH / 2) : Math.max(innerY + innerH - artPixelH, Math.min(innerY, rawOriginY));
        const cMin = Math.max(0, Math.floor((innerX - originX) / cell));
        const cMax = Math.min(artCols - 1, Math.ceil((innerX + innerW - originX) / cell));
        const rMin = Math.max(0, Math.floor((innerY - originY) / cell));
        const rMax = Math.min(artRows - 1, Math.ceil((innerY + innerH - originY) / cell));
        for (let r = rMin; r <= rMax; r++) {
          const rowStr = frame[r] || "";
          for (let c = cMin; c <= cMax; c++) {
            const ch = rowStr[c] || ".";
            const pxColor = resolvePixelColor(ch, palette, skin);
            if (!pxColor && !drawOffDots) continue;
            const x = originX + c * cell + halfGap;
            const y = originY + r * cell + halfGap;
            ctx.fillStyle = pxColor || skin.off;
            if (pixelStyle === "matrix_dot") {
              ctx.beginPath();
              ctx.arc(x + drawSz / 2, y + drawSz / 2, drawSz * 0.44, 0, Math.PI * 2);
              ctx.fill();
            } else if (pixelStyle === "lcd_round") {
              ctx.beginPath();
              ctx.roundRect(x, y, drawSz, drawSz, Math.max(1, drawSz * 0.25));
              ctx.fill();
            } else {
              ctx.fillRect(x, y, drawSz, drawSz);
            }
          }
        }
      }
    };

    const drawBeamLine = (halfW, halfH, alpha) => {
      ctx.save();
      ctx.globalAlpha = Math.max(0, Math.min(1, alpha));
      ctx.fillStyle = skin.glow;
      ctx.fillRect(cx - halfW - 3, cy - halfH - 2, (halfW + 3) * 2, (halfH + 2) * 2);
      ctx.fillStyle = skin.beam;
      ctx.fillRect(cx - halfW, cy - halfH, halfW * 2, halfH * 2);
      ctx.restore();
    };

    const drawBeamDot = (radius, alpha) => {
      ctx.save();
      ctx.globalAlpha = Math.max(0, Math.min(1, alpha));
      ctx.fillStyle = skin.glow;
      ctx.beginPath();
      ctx.arc(cx, cy, radius * 2.2, 0, Math.PI * 2);
      ctx.fill();
      ctx.fillStyle = skin.beam;
      ctx.beginPath();
      ctx.arc(cx, cy, radius, 0, Math.PI * 2);
      ctx.fill();
      ctx.restore();
    };

    if (!crtState || crtState.phase === "STEADY") {
      drawFullMatrix();
    } else if (crtState.phase === "OPEN_DOT") {
      const r = 1.6 + easeOutCubic(crtState.p) * 3.0;
      drawBeamDot(r, 0.4 + 0.6 * crtState.p);
    } else if (crtState.phase === "OPEN_LINE") {
      const hw = Math.max(3, (innerW / 2) * easeOutCubic(crtState.p));
      drawBeamLine(hw, 1.35, 0.95);
    } else if (crtState.phase === "OPEN_EXPAND") {
      const hh = Math.max(2, (innerH / 2) * easeOutCubic(crtState.p));
      ctx.save();
      ctx.beginPath();
      ctx.rect(innerX, cy - hh, innerW, hh * 2);
      ctx.clip();
      drawFullMatrix();
      ctx.restore();
      const edgeAlpha = (1 - crtState.p) * 0.75;
      if (edgeAlpha > 0.04) {
        ctx.save();
        ctx.globalAlpha = edgeAlpha;
        ctx.fillStyle = skin.beam;
        ctx.fillRect(innerX, cy - hh, innerW, 1.5);
        ctx.fillRect(innerX, cy + hh - 1.5, innerW, 1.5);
        ctx.restore();
      }
    } else if (crtState.phase === "CLOSE_LINE") {
      const hh = Math.max(1.5, (innerH / 2) * (1 - easeInCubic(crtState.p)));
      ctx.save();
      ctx.beginPath();
      ctx.rect(innerX, cy - hh, innerW, hh * 2);
      ctx.clip();
      drawFullMatrix();
      ctx.restore();
      if (crtState.p > 0.55) {
        drawBeamLine(innerW / 2, 1.35, (crtState.p - 0.55) / 0.45);
      }
    } else if (crtState.phase === "CLOSE_DOT_SHRINK") {
      const hw = Math.max(2.6, (innerW / 2) * (1 - easeInCubic(crtState.p)));
      drawBeamLine(hw, 1.4, 0.95);
    } else if (crtState.phase === "CLOSE_DOT_FADE") {
      const fade = 1 - crtState.p;
      drawBeamDot(1.2 + 2.4 * fade, fade);
    }

    ctx.restore();
  }

  // ---- Studio State ----
  const state = {
    pack: deepClone(STARTER_PACK),
    selectedItemIdx: 0,
    editVariant: "zh", // "zh" (shared primary) | "en" (optional wide English spacebar)
    previewSpace: "zh", // "zh" | "en"
    selectedFrameIdx: 0,
    tool: "draw",
    activeColorIdx: -1, // -1 = '#' theme monochrome LCD ink; 0..255 = xterm-256 basic color code
    paletteExpanded: false,
    onionSkin: true,
    skin: "casio",
    playing: true,
    animFrameIdx: 0,
    lastAnimMs: 0,
    crtDemoStartMs: 0,
    undoStack: [],
    painting: false,
    paintValue: "#",
    lastPaintedKey: "",
    editGeo: { padX: 0, padY: 0, cell: 24 },
    selectedCamKfIdx: 0,
    camDragMode: false,
    camDragging: false,
    camStartMs: performance.now(),
    simMatch: null,
    simStartMs: 0,
    simUntilMs: 0,
    simFrameIdx: 0,
    simLastMs: 0,
  };

  const $ = (id) => document.getElementById(id);

  function currentItem() {
    return state.pack.items[state.selectedItemIdx] || state.pack.items[0];
  }

  function isInheritedEn() {
    return state.editVariant === "en" && !currentItem().en_variant;
  }

  function activeGrid() {
    const it = currentItem();
    if (state.editVariant === "en" && it.en_variant) return it.en_variant;
    return it;
  }

  function currentFrame() {
    const grid = activeGrid();
    return grid.frames[state.selectedFrameIdx] || grid.frames[0];
  }

  function resolvePreviewGrid(it, spaceMode) {
    if (spaceMode === "en" && it.en_variant) {
      return { grid: it.en_variant, label: "英文自訂寬版" };
    }
    return { grid: it, label: spaceMode === "en" ? "英文鍵（沿用注音版）" : "注音空白鍵" };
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
      editVariant: state.editVariant,
      frameIdx: state.selectedFrameIdx,
      cols: it.cols,
      rows: it.rows,
      palette: it.palette ? deepClone(it.palette) : null,
      frames: deepClone(it.frames),
      en_variant: it.en_variant ? deepClone(it.en_variant) : null,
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
    state.editVariant = snap.editVariant || "zh";
    it.cols = snap.cols;
    it.rows = snap.rows;
    if (snap.palette) {
      it.palette = snap.palette;
    } else {
      delete it.palette;
    }
    it.frames = snap.frames;
    if (snap.en_variant) {
      it.en_variant = snap.en_variant;
    } else {
      delete it.en_variant;
    }
    const grid = activeGrid();
    state.selectedFrameIdx = Math.min(snap.frameIdx, grid.frames.length - 1);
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

  function syncVariantBar() {
    const it = currentItem();
    const hasEn = Boolean(it.en_variant);
    const isEnTab = state.editVariant === "en";
    $("psVarZhBtn").classList.toggle("active", !isEnTab);
    $("psVarZhBtn").setAttribute("aria-selected", String(!isEnTab));
    $("psVarEnBtn").classList.toggle("active", isEnTab);
    $("psVarEnBtn").setAttribute("aria-selected", String(isEnTab));
    const badge = $("psVarEnBadge");
    badge.textContent = hasEn ? `已自訂 ${it.en_variant.cols}×${it.en_variant.rows}` : "沿用注音版";
    badge.classList.toggle("custom", hasEn);
    $("psCreateEnBtn").hidden = !isEnTab || hasEn;
    $("psDeleteEnBtn").hidden = !isEnTab || !hasEn;
    $("psVarEnHint").hidden = !(isEnTab && !hasEn);
  }

  function syncItemInputs() {
    const it = currentItem();
    const grid = activeGrid();
    if (state.selectedFrameIdx >= grid.frames.length) {
      state.selectedFrameIdx = Math.max(0, grid.frames.length - 1);
    }
    const varTag = state.editVariant === "en"
      ? (it.en_variant ? "英文寬版" : "英文沿用注音預覽")
      : "注音共用主版";
    $("psEditorTitle").textContent = it.name || it.id;
    $("psGridBadge").textContent = `${varTag} · ${grid.cols} × ${grid.rows} · ${grid.frames.length} 影格 · ${it.fps} FPS · ${(it.duration_ms / 1000).toFixed(1)} 秒`;
    $("psItemId").value = it.id;
    $("psItemName").value = it.name;
    $("psItemCategory").value = it.category || "custom";
    $("psItemTriggers").value = (it.triggers || []).join(", ");
    $("psItemCols").value = grid.cols;
    $("psItemRows").value = grid.rows;
    $("psItemCols").disabled = isInheritedEn();
    $("psItemRows").disabled = isInheritedEn();
    $("psItemFps").value = it.fps;
    $("psItemDur").value = it.duration_ms;
    $("psDurSecHint").textContent = `${(it.duration_ms / 1000).toFixed(1)} 秒`;
    $("psItemStyle").value = it.pixel_style || "lcd_square";
    $("psItemLoop").checked = it.loop !== false;
    $("psFrameCount").textContent = `${state.selectedFrameIdx + 1} / ${grid.frames.length}`;
    const budgetEl = $("psCellBudget");
    if (budgetEl) {
      const cells = grid.cols * grid.rows;
      budgetEl.textContent = `${cells} / ${LIMITS.MAX_FRAME_CELLS}`;
      budgetEl.style.color = cells > LIMITS.MAX_FRAME_CELLS ? "#e11d48" : "";
    }
    syncVariantBar();
    renderCameraPanel();
  }

  function makeCameraPreset(preset, cols, rows, durationMs) {
    const dur = Math.max(1800, clampInt(durationMs, LIMITS.MIN_DUR, LIMITS.MAX_DUR, 3600));
    const tPan = Math.round(dur * 0.65);
    const tEnd = dur;
    const isTall = rows > cols * 1.1;
    const fitWidthZoom = Math.max(1.8, Math.min(7.5, Number(((2.33 * rows) / Math.max(cols, 1)).toFixed(2))));
    const wideZoom = Math.max(2.0, Math.min(5.0, Number((Math.max(cols / Math.max(rows * 2.1, 1), 2.4)).toFixed(2))));
    const sqZoom = 2.6;
    if (preset === "top_down") {
      return {
        loop: false,
        keyframes: [
          { at_ms: 0, cx: 0.5, cy: 0.14, zoom: isTall ? fitWidthZoom : 2.8 },
          { at_ms: tPan, cx: 0.5, cy: 0.86, zoom: isTall ? fitWidthZoom : 2.8 },
          { at_ms: tEnd, cx: 0.5, cy: 0.5, zoom: 1.0 },
        ],
      };
    }
    if (preset === "bottom_up") {
      return {
        loop: false,
        keyframes: [
          { at_ms: 0, cx: 0.5, cy: 0.86, zoom: isTall ? fitWidthZoom : 2.8 },
          { at_ms: tPan, cx: 0.5, cy: 0.14, zoom: isTall ? fitWidthZoom : 2.8 },
          { at_ms: tEnd, cx: 0.5, cy: 0.5, zoom: 1.0 },
        ],
      };
    }
    if (preset === "left_right") {
      return {
        loop: false,
        keyframes: [
          { at_ms: 0, cx: 0.14, cy: 0.5, zoom: wideZoom },
          { at_ms: tPan, cx: 0.86, cy: 0.5, zoom: wideZoom },
          { at_ms: tEnd, cx: 0.5, cy: 0.5, zoom: 1.0 },
        ],
      };
    }
    if (preset === "right_left") {
      return {
        loop: false,
        keyframes: [
          { at_ms: 0, cx: 0.86, cy: 0.5, zoom: wideZoom },
          { at_ms: tPan, cx: 0.14, cy: 0.5, zoom: wideZoom },
          { at_ms: tEnd, cx: 0.5, cy: 0.5, zoom: 1.0 },
        ],
      };
    }
    return {
      loop: false,
      keyframes: [
        { at_ms: 0, cx: 0.5, cy: 0.5, zoom: sqZoom },
        { at_ms: tEnd, cx: 0.5, cy: 0.5, zoom: 1.0 },
      ],
    };
  }

  function renderCameraPanel() {
    const it = currentItem();
    const hasCam = Boolean(it.camera && Array.isArray(it.camera.keyframes) && it.camera.keyframes.length >= 2);
    const enCb = $("psCamEnabled");
    const loopWrap = $("psCamLoopWrap");
    const dragWrap = $("psCamDragWrap");
    const controls = $("psCamControls");
    const listEl = $("psCamKfList");
    if (!enCb || !controls || !listEl) return;
    enCb.checked = hasCam;
    loopWrap.hidden = !hasCam;
    dragWrap.hidden = !hasCam;
    controls.hidden = !hasCam;
    if (!hasCam) {
      state.camDragMode = false;
      $("psCamDragMode").checked = false;
      listEl.innerHTML = "";
      return;
    }
    $("psCamLoop").checked = Boolean(it.camera.loop);
    $("psCamDragMode").checked = state.camDragMode;
    if (state.selectedCamKfIdx >= it.camera.keyframes.length) {
      state.selectedCamKfIdx = it.camera.keyframes.length - 1;
    }
    listEl.innerHTML = "";
    it.camera.keyframes.forEach((kf, idx) => {
      const row = document.createElement("div");
      row.className = "ps-cam-kf-row" + (idx === state.selectedCamKfIdx ? " active" : "");
      row.addEventListener("click", (ev) => {
        if (ev.target && ev.target.tagName === "INPUT") return;
        state.selectedCamKfIdx = idx;
        renderCameraPanel();
        renderPaletteBar();
        renderEditCanvas();
      });

      const tag = document.createElement("span");
      tag.className = "ps-cam-kf-tag";
      tag.textContent = `鏡 ${idx + 1}`;
      row.appendChild(tag);

      const mkInput = (labelText, value, min, max, step, isInt, onChange) => {
        const lbl = document.createElement("label");
        lbl.textContent = labelText;
        const inp = document.createElement("input");
        inp.type = "number";
        inp.min = String(min);
        inp.max = String(max);
        inp.step = String(step);
        inp.value = isInt ? String(value) : Number(value).toFixed(2);
        inp.addEventListener("change", () => {
          const parsed = isInt ? parseInt(inp.value, 10) : parseFloat(inp.value);
          if (!Number.isFinite(parsed)) return;
          const clamped = Math.max(min, Math.min(max, parsed));
          onChange(clamped);
          state.camStartMs = performance.now();
          renderCameraPanel();
          renderPaletteBar();
        renderEditCanvas();
          renderPreviewFrame();
          renderValidation();
        });
        lbl.appendChild(inp);
        return lbl;
      };

      row.appendChild(mkInput("時間 ms", kf.at_ms, 0, LIMITS.MAX_DUR, 100, true, (v) => { kf.at_ms = v; }));
      row.appendChild(mkInput("水平 cx", kf.cx, 0, 1, 0.05, false, (v) => { kf.cx = Number(v.toFixed(3)); }));
      row.appendChild(mkInput("垂直 cy", kf.cy, 0, 1, 0.05, false, (v) => { kf.cy = Number(v.toFixed(3)); }));
      row.appendChild(mkInput("倍率 zoom", kf.zoom, LIMITS.MIN_CAM_ZOOM, LIMITS.MAX_CAM_ZOOM, 0.2, false, (v) => { kf.zoom = Number(v.toFixed(2)); }));

      const delBtn = document.createElement("button");
      delBtn.type = "button";
      delBtn.className = "ps-btn sm danger";
      delBtn.textContent = "刪";
      delBtn.disabled = it.camera.keyframes.length <= LIMITS.MIN_CAM_KF;
      delBtn.addEventListener("click", (ev) => {
        ev.stopPropagation();
        if (it.camera.keyframes.length <= LIMITS.MIN_CAM_KF) return;
        it.camera.keyframes.splice(idx, 1);
        state.selectedCamKfIdx = Math.min(state.selectedCamKfIdx, it.camera.keyframes.length - 1);
        state.camStartMs = performance.now();
        renderCameraPanel();
        renderPaletteBar();
        renderEditCanvas();
        renderValidation();
      });
      row.appendChild(delBtn);
      listEl.appendChild(row);
    });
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
      renderMatrix(thumb, it.frames[0], it.cols, it.rows, "casio", it.pixel_style, { pad: 2, palette: it.palette });

      const meta = document.createElement("div");
      meta.className = "ps-item-meta";
      const nameEl = document.createElement("div");
      nameEl.className = "ps-item-name";
      nameEl.textContent = it.name;
      if (it.en_variant) {
        const tag = document.createElement("span");
        tag.className = "ps-item-en-tag";
        tag.textContent = "EN";
        nameEl.appendChild(tag);
      }
      const trigEl = document.createElement("div");
      trigEl.className = "ps-item-trigs";
      trigEl.textContent = (it.triggers || []).join(" · ");
      meta.appendChild(nameEl);
      meta.appendChild(trigEl);

      btn.appendChild(thumb);
      btn.appendChild(meta);
      btn.addEventListener("click", () => {
        state.selectedItemIdx = idx;
        state.editVariant = "zh";
        state.selectedFrameIdx = 0;
        state.selectedCamKfIdx = 0;
        state.camStartMs = performance.now();
        state.animFrameIdx = 0;
        state.crtDemoStartMs = 0;
        renderAll();
      });
      list.appendChild(btn);
    });
  }

  function renderEditCanvas() {
    const it = currentItem();
    const grid = activeGrid();
    const canvas = $("psEditCanvas");
    const targetCell = clampInt(
      Math.floor(Math.min(640 / Math.max(grid.cols, 11), 460 / Math.max(grid.rows, 9))),
      6,
      40,
      24,
    );
    const pad = 10;
    const w = grid.cols * targetCell + pad * 2;
    const h = grid.rows * targetCell + pad * 2;
    if (canvas.width !== w || canvas.height !== h) {
      canvas.width = w;
      canvas.height = h;
    }
    const onion = state.onionSkin && state.selectedFrameIdx > 0
      ? grid.frames[state.selectedFrameIdx - 1]
      : null;
    const activeCamKf = (it.camera && it.camera.keyframes && it.camera.keyframes[state.selectedCamKfIdx]) || null;
    const camOv = activeCamKf ? {
      cx: activeCamKf.cx,
      cy: activeCamKf.cy,
      zoom: activeCamKf.zoom,
      spaceAspect: state.previewSpace === "en" ? (288 / 76) : (196 / 84),
    } : null;
    state.editGeo = renderMatrix(
      canvas,
      currentFrame(),
      grid.cols,
      grid.rows,
      state.skin,
      it.pixel_style,
      { pad, showGrid: true, onionFrame: onion, cameraOverlay: camOv, palette: it.palette },
    );
    canvas.style.opacity = isInheritedEn() ? "0.68" : "1";
    $("psAsciiPreview").textContent = currentFrame().join("\n");
  }

  function renderFrameStrip() {
    const it = currentItem();
    const grid = activeGrid();
    const strip = $("psFrameStrip");
    strip.innerHTML = "";
    grid.frames.forEach((frame, idx) => {
      const tile = document.createElement("button");
      tile.type = "button";
      tile.className = "ps-frame-tile" + (idx === state.selectedFrameIdx ? " active" : "");
      const c = document.createElement("canvas");
      c.width = 66;
      c.height = 42;
      renderMatrix(c, frame, grid.cols, grid.rows, state.skin, it.pixel_style, { pad: 3, palette: it.palette });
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
      const enCount = state.pack.items.filter((i) => Boolean(i.en_variant)).length;
      details.textContent = `${(res.bytes / 1024).toFixed(2)} KB / 1 MB · 共 ${state.pack.items.length} 組圖案（含 ${enCount} 組獨立英文寬版）· 符合 kw-pixel-v1 規範`;
    } else {
      details.textContent = res.errors.slice(0, 3).join("；");
    }
    $("psPackSummary").textContent = `${state.pack.pack_id} · v${state.pack.version}`;
  }

  function renderPreviewFrame(crtState = null, camElapsedMs = null) {
    const it = currentItem();
    const resolved = resolvePreviewGrid(it, state.previewSpace);
    const grid = resolved.grid;
    const idx = state.playing ? (state.animFrameIdx % grid.frames.length) : Math.min(state.selectedFrameIdx, grid.frames.length - 1);
    const frame = grid.frames[idx] || grid.frames[0];
    const canvas = $("psPreviewCanvas");
    const wrap = $("psLcdScreenWrap");
    const isEn = state.previewSpace === "en";
    // Match real Android Spacebar proportions (Zhuyin ~2.2:1, English ~3.1:1)
    const wantW = isEn ? 288 : 204;
    const wantH = 92;
    if (canvas.width !== wantW || canvas.height !== wantH) {
      canvas.width = wantW;
      canvas.height = wantH;
    }
    wrap.classList.toggle("ratio-en", isEn);
    wrap.classList.toggle("ratio-zh", !isEn);
    const camPose = it.camera
      ? evaluateCameraPose(it.camera, camElapsedMs !== null ? camElapsedMs : Math.max(0, performance.now() - state.camStartMs))
      : null;
    renderSpaceLcd(canvas, frame, grid.cols, grid.rows, state.skin, it.pixel_style, crtState, camPose, it.palette);
    const zoomTag = camPose ? ` · ${camPose.zoom.toFixed(1)}×` : "";
    $("psLcdModeMeta").textContent = `SPACE LCD · ${resolved.label}${zoomTag}`;
    $("psPreviewLabel").textContent = `${String(it.id || "").toUpperCase()} · ${(it.duration_ms / 1000).toFixed(1)}s`;
    $("psPreviewFrameIdx").textContent = `F${idx + 1}/${grid.frames.length}`;
    document.querySelectorAll("[data-prev-space]").forEach((b) => {
      b.classList.toggle("active", b.getAttribute("data-prev-space") === state.previewSpace);
    });
  }

  function selectBrushColor(colorIdx) {
    state.activeColorIdx = colorIdx;
    if (state.tool === "erase" || state.tool === "eyedrop") {
      state.tool = "draw";
      document.querySelectorAll("[data-tool]").forEach((b) => b.classList.toggle("active", b.getAttribute("data-tool") === "draw"));
    }
    renderPaletteBar();
  }

  function renderPaletteBar() {
    const it = currentItem();
    const skin = SKINS[state.skin] || SKINS.casio;
    const sw = $("psActiveSwatch");
    const lbl = $("psActiveColorLabel");
    if (!sw || !lbl) return;
    if (state.activeColorIdx < 0) {
      sw.style.background = skin.on;
      lbl.textContent = "# 主題單色墨點（跟隨鍵盤主題）";
    } else {
      const hex = colorHexFor256(state.activeColorIdx);
      const existingSym = it.palette
        ? (Object.entries(it.palette).find(([, v]) => v === state.activeColorIdx)?.[0] || "自動指派")
        : "自動指派";
      sw.style.background = hex;
      lbl.textContent = `色碼 ${state.activeColorIdx}（${hex.toUpperCase()} · 符號 ${existingSym}）`;
    }

    const qWrap = $("psQuickSwatches");
    if (qWrap) {
      qWrap.innerHTML = "";
      QUICK_256_PRESETS.forEach((p) => {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "ps-qswatch" + (state.activeColorIdx === p.idx ? " active" : "");
        const dot = document.createElement("span");
        dot.className = "ps-qdot";
        dot.style.background = p.idx < 0 ? skin.on : colorHexFor256(p.idx);
        b.appendChild(dot);
        const txt = document.createElement("span");
        txt.textContent = p.label;
        b.appendChild(txt);
        b.title = p.idx < 0 ? "使用主題單色墨點 (#)" : `xterm-256 色碼 ${p.idx} (${colorHexFor256(p.idx)})`;
        b.addEventListener("click", () => selectBrushColor(p.idx));
        qWrap.appendChild(b);
      });
    }

    const usedRow = $("psUsedPaletteRow");
    if (usedRow) {
      const entries = it.palette ? Object.entries(it.palette) : [];
      if (entries.length === 0) {
        usedRow.hidden = true;
        usedRow.innerHTML = "";
      } else {
        usedRow.hidden = false;
        usedRow.innerHTML = "";
        const head = document.createElement("span");
        head.textContent = `本圖已用彩點 (${entries.length}/${LIMITS.MAX_PALETTE_COLORS})：`;
        usedRow.appendChild(head);
        entries.forEach(([sym, idx]) => {
          const b = document.createElement("button");
          b.type = "button";
          b.className = "ps-qswatch" + (state.activeColorIdx === idx ? " active" : "");
          const dot = document.createElement("span");
          dot.className = "ps-qdot";
          dot.style.background = colorHexFor256(idx);
          b.appendChild(dot);
          const txt = document.createElement("span");
          txt.textContent = `${sym}:${idx}`;
          b.appendChild(txt);
          b.title = `符號 '${sym}' → 色碼 ${idx} (${colorHexFor256(idx)})`;
          b.addEventListener("click", () => selectBrushColor(idx));
          usedRow.appendChild(b);
        });
      }
    }

    const panel = $("psFull256Panel");
    if (panel) {
      panel.hidden = !state.paletteExpanded;
      const toggleBtn = $("psToggle256Btn");
      if (toggleBtn) toggleBtn.textContent = state.paletteExpanded ? "收合完整 256 色盤 ▴" : "展開完整 256 色盤 ▾";
      if (state.paletteExpanded) {
        panel.querySelectorAll(".ps-c256").forEach((el) => {
          el.classList.toggle("active", Number(el.getAttribute("data-c256")) === state.activeColorIdx);
        });
      }
    }
  }

  function buildFull256GridsOnce() {
    const g16 = $("psGridAnsi16");
    const g216 = $("psGridCube216");
    const g24 = $("psGridGray24");
    if (!g16 || !g216 || !g24 || g16.childElementCount > 0) return;
    const mkBtn = (idx) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "ps-c256";
      b.setAttribute("data-c256", String(idx));
      b.style.background = colorHexFor256(idx);
      b.title = `色碼 ${idx} · ${colorHexFor256(idx).toUpperCase()}`;
      b.addEventListener("click", () => {
        selectBrushColor(idx);
        setStatus(`已選取 256 色碼 #${idx}（${colorHexFor256(idx).toUpperCase()}），點畫布即可繪製！`);
      });
      return b;
    };
    for (let i = 0; i < 16; i++) g16.appendChild(mkBtn(i));
    for (let i = 16; i < 232; i++) g216.appendChild(mkBtn(i));
    for (let i = 232; i < 256; i++) g24.appendChild(mkBtn(i));
  }

  function renderAll() {
    syncItemInputs();
    renderPaletteBar();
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
    const grid = activeGrid();
    if (col < 0 || col >= grid.cols || row < 0 || row >= grid.rows) return null;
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
      const it = currentItem();
      if (state.camDragMode && it.camera && it.camera.keyframes[state.selectedCamKfIdx]) {
        const rect = canvas.getBoundingClientRect();
        const scaleX = canvas.width / rect.width;
        const scaleY = canvas.height / rect.height;
        const grid = activeGrid();
        const cx = ((e.clientX - rect.left) * scaleX - state.editGeo.padX) / Math.max(1, grid.cols * state.editGeo.cell);
        const cy = ((e.clientY - rect.top) * scaleY - state.editGeo.padY) / Math.max(1, grid.rows * state.editGeo.cell);
        const kf = it.camera.keyframes[state.selectedCamKfIdx];
        kf.cx = Number(Math.max(0, Math.min(1, cx)).toFixed(3));
        kf.cy = Number(Math.max(0, Math.min(1, cy)).toFixed(3));
        state.camDragging = true;
        canvas.setPointerCapture(e.pointerId);
        renderCameraPanel();
        renderPaletteBar();
        renderEditCanvas();
        renderPreviewFrame(null, kf.at_ms);
        renderValidation();
        return;
      }
      if (isInheritedEn()) {
        setStatus("目前為「沿用注音版」預覽，請先點擊上方「+ 建立英文寬版」再繪製英文空白鍵專用圖形。", true);
        return;
      }
      const pos = cellFromEvent(e);
      if (!pos) return;
      if (state.tool === "eyedrop") {
        const picked = currentFrame()[pos.row][pos.col];
        if (picked === ".") {
          state.tool = "erase";
          document.querySelectorAll("[data-tool]").forEach((b) => b.classList.toggle("active", b.getAttribute("data-tool") === "erase"));
          setStatus("吸管：已吸取空白點（切換為橡皮擦）。");
        } else if (picked === "#") {
          selectBrushColor(-1);
          setStatus("吸管：已吸取 # 主題單色墨點。");
        } else if (it.palette && Object.prototype.hasOwnProperty.call(it.palette, picked)) {
          selectBrushColor(it.palette[picked]);
          setStatus(`吸管：已吸取符號 '${picked}'（色碼 ${it.palette[picked]} · ${colorHexFor256(it.palette[picked]).toUpperCase()}）。`);
        }
        return;
      }
      canvas.setPointerCapture(e.pointerId);
      pushUndo();
      state.painting = true;
      state.lastPaintedKey = "";
      if (e.button === 2 || state.tool === "erase") {
        state.paintValue = ".";
      } else {
        const curChar = currentFrame()[pos.row][pos.col];
        let targetSym = "#";
        if (state.activeColorIdx >= 0) {
          const sym = ensureSymbolForColor(it, state.activeColorIdx);
          if (!sym) {
            state.painting = false;
            setStatus(`單張圖案最多 ${LIMITS.MAX_PALETTE_COLORS} 種 256 色碼，請先點「清理未用色」。`, true);
            return;
          }
          targetSym = sym;
        }
        state.paintValue = curChar === targetSym ? "." : targetSym;
      }
      paintCell(pos.row, pos.col, state.paintValue);
      renderPaletteBar();
    });
    canvas.addEventListener("pointermove", (e) => {
      if (state.camDragging) {
        const it = currentItem();
        const kf = it.camera && it.camera.keyframes[state.selectedCamKfIdx];
        if (!kf) return;
        const rect = canvas.getBoundingClientRect();
        const scaleX = canvas.width / rect.width;
        const scaleY = canvas.height / rect.height;
        const grid = activeGrid();
        const cx = ((e.clientX - rect.left) * scaleX - state.editGeo.padX) / Math.max(1, grid.cols * state.editGeo.cell);
        const cy = ((e.clientY - rect.top) * scaleY - state.editGeo.padY) / Math.max(1, grid.rows * state.editGeo.cell);
        kf.cx = Number(Math.max(0, Math.min(1, cx)).toFixed(3));
        kf.cy = Number(Math.max(0, Math.min(1, cy)).toFixed(3));
        renderCameraPanel();
        renderPaletteBar();
        renderEditCanvas();
        renderPreviewFrame(null, kf.at_ms);
        return;
      }
      if (!state.painting) return;
      const pos = cellFromEvent(e);
      if (!pos) return;
      paintCell(pos.row, pos.col, state.paintValue);
    });
    const endPaint = () => {
      if (state.camDragging) {
        state.camDragging = false;
        renderValidation();
      }
      state.painting = false;
      state.lastPaintedKey = "";
    };
    canvas.addEventListener("pointerup", endPaint);
    canvas.addEventListener("pointercancel", endPaint);
  }

  // ---- Transform Helpers ----
  function transformCurrentFrame(fn, label) {
    if (isInheritedEn()) {
      setStatus("目前為「沿用注音版」預覽，請先點擊「+ 建立英文寬版」再編輯。", true);
      return;
    }
    pushUndo();
    const grid = activeGrid();
    grid.frames[state.selectedFrameIdx] = fn(currentFrame(), grid.cols, grid.rows);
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
    const now = performance.now();
    state.simMatch = match.item;
    state.simFrameIdx = 0;
    state.simStartMs = now;
    state.simLastMs = now;
    state.simUntilMs = now + (match.item.duration_ms || 2200);
    const resolved = resolvePreviewGrid(match.item, state.previewSpace);
    $("psSimIdle").hidden = true;
    $("psSimActive").hidden = false;
    $("psSimMatchName").textContent = match.item.name;
    $("psSimMatchTrigger").textContent = `命中「${match.trigger}」· ${(match.item.duration_ms / 1000).toFixed(1)}s · ${resolved.label}`;
    const simCanvas = $("psSimCanvas");
    simCanvas.width = state.previewSpace === "en" ? 168 : 116;
    simCanvas.height = 44;
    renderSpaceLcd(
      simCanvas,
      resolved.grid.frames[0],
      resolved.grid.cols,
      resolved.grid.rows,
      state.skin,
      match.item.pixel_style,
      computeCrtState(0, match.item.duration_ms || 2200),
      match.item.camera ? evaluateCameraPose(match.item.camera, 0) : null,
      match.item.palette,
    );
  }

  // ---- Animation Loop ----
  function tick(now) {
    const it = currentItem();
    if (it) {
      const resolved = resolvePreviewGrid(it, state.previewSpace);
      const grid = resolved.grid;
      if (state.crtDemoStartMs > 0) {
        const totalDur = clampInt(it.duration_ms, LIMITS.MIN_DUR, LIMITS.MAX_DUR, 2200);
        const elapsed = now - state.crtDemoStartMs;
        if (elapsed >= totalDur) {
          state.crtDemoStartMs = 0;
          renderPreviewFrame(null);
        } else {
          const interval = 1000 / Math.max(1, it.fps || 4);
          if (grid.frames.length > 1) {
            const rawIdx = Math.floor(elapsed / interval);
            state.animFrameIdx = it.loop !== false ? (rawIdx % grid.frames.length) : Math.min(rawIdx, grid.frames.length - 1);
          } else {
            state.animFrameIdx = 0;
          }
          renderPreviewFrame(computeCrtState(elapsed, totalDur), elapsed);
        }
      } else if (state.playing && (grid.frames.length > 0 || it.camera)) {
        const interval = it.camera ? 30 : (1000 / Math.max(1, it.fps || 4));
        if (now - state.lastAnimMs >= interval) {
          state.lastAnimMs = now;
          if (!it.camera) {
            if (it.loop !== false) {
              state.animFrameIdx = (state.animFrameIdx + 1) % grid.frames.length;
            } else {
              state.animFrameIdx = Math.min(state.animFrameIdx + 1, grid.frames.length - 1);
            }
            renderPreviewFrame(null);
          } else {
            const camElapsed = Math.max(0, now - state.camStartMs);
            const fInterval = 1000 / Math.max(1, it.fps || 4);
            const rawF = Math.floor(camElapsed / fInterval);
            state.animFrameIdx = it.loop !== false ? (rawF % grid.frames.length) : Math.min(rawF, grid.frames.length - 1);
            renderPreviewFrame(null, camElapsed);
          }
        }
      }
    }

    if (state.simMatch) {
      if (now >= state.simUntilMs) {
        state.simMatch = null;
        $("psSimActive").hidden = true;
        $("psSimIdle").hidden = false;
        $("psSimIdle").textContent = "CRT 電視動畫已收束熄滅 · 可再次輸入文字測試觸發";
      } else {
        const simIt = state.simMatch;
        const resolved = resolvePreviewGrid(simIt, state.previewSpace);
        const grid = resolved.grid;
        const totalDur = Math.max(1, state.simUntilMs - state.simStartMs);
        const elapsed = Math.max(0, now - state.simStartMs);
        const simInterval = 1000 / Math.max(1, simIt.fps || 4);
        const rawIdx = Math.floor(elapsed / simInterval);
        state.simFrameIdx = simIt.loop !== false ? (rawIdx % grid.frames.length) : Math.min(rawIdx, grid.frames.length - 1);
        renderSpaceLcd(
          $("psSimCanvas"),
          grid.frames[state.simFrameIdx] || grid.frames[0],
          grid.cols,
          grid.rows,
          state.skin,
          simIt.pixel_style,
          computeCrtState(elapsed, totalDur),
          simIt.camera ? evaluateCameraPose(simIt.camera, elapsed) : null,
          simIt.palette,
        );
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
    $("psInvertBtn").addEventListener("click", () => {
      const it = currentItem();
      const fillSym = state.activeColorIdx >= 0 ? (ensureSymbolForColor(it, state.activeColorIdx) || "#") : "#";
      transformCurrentFrame((f) => f.map((row) => Array.from(row).map((ch) => (ch === "." ? fillSym : ".")).join("")), "已反轉亮暗像素");
    });
    $("psClearFrameBtn").addEventListener("click", () => transformCurrentFrame((_, c, r) => makeBlankFrame(c, r), "已清空目前影格"));

    // 256-Color Palette Controls
    buildFull256GridsOnce();
    $("psToggle256Btn")?.addEventListener("click", () => {
      state.paletteExpanded = !state.paletteExpanded;
      renderPaletteBar();
    });
    $("psPrunePalBtn")?.addEventListener("click", () => {
      const it = currentItem();
      pushUndo();
      const removed = pruneUnusedPalette(it);
      renderAll();
      setStatus(removed > 0 ? `已清理 ${removed} 個未使用的色碼。` : "目前沒有未使用的色碼。");
    });

    // Variant Tabs (Zhuyin shared primary vs Optional wide English Spacebar)
    $("psVarZhBtn").addEventListener("click", () => {
      state.editVariant = "zh";
      state.previewSpace = "zh";
      state.selectedFrameIdx = 0;
      state.animFrameIdx = 0;
      state.crtDemoStartMs = 0;
      renderAll();
    });
    $("psVarEnBtn").addEventListener("click", () => {
      state.editVariant = "en";
      state.previewSpace = "en";
      state.selectedFrameIdx = 0;
      state.animFrameIdx = 0;
      state.crtDemoStartMs = 0;
      renderAll();
    });
    $("psCreateEnBtn").addEventListener("click", () => {
      const it = currentItem();
      if (it.en_variant) return;
      pushUndo();
      const targetCols = 32;
      const targetRows = clampInt(it.rows, LIMITS.MIN_ROWS, LIMITS.MAX_ROWS, 8);
      it.en_variant = {
        cols: targetCols,
        rows: targetRows,
        frames: it.frames.map((f) => resizeFrame(f, targetCols, targetRows)),
      };
      state.editVariant = "en";
      state.previewSpace = "en";
      state.selectedFrameIdx = 0;
      state.animFrameIdx = 0;
      renderAll();
      setStatus(`已建立英文寬空白鍵專屬版（${targetCols} × ${targetRows}，已將注音原圖置中展開）。`);
    });
    $("psDeleteEnBtn").addEventListener("click", () => {
      const it = currentItem();
      if (!it.en_variant) return;
      pushUndo();
      delete it.en_variant;
      state.selectedFrameIdx = 0;
      state.animFrameIdx = 0;
      renderAll();
      setStatus("已移除獨立英文寬版，英文空白鍵將自動沿用注音版圖形置中鋪滿。");
    });

    // Frames
    $("psAddFrameBtn").addEventListener("click", () => {
      if (isInheritedEn()) {
        setStatus("請先點擊「+ 建立英文寬版」再新增英文版影格。", true);
        return;
      }
      const grid = activeGrid();
      if (grid.frames.length >= LIMITS.MAX_FRAMES) {
        setStatus(`單一圖案最多 ${LIMITS.MAX_FRAMES} 個影格。`, true);
        return;
      }
      pushUndo();
      grid.frames.splice(state.selectedFrameIdx + 1, 0, makeBlankFrame(grid.cols, grid.rows));
      state.selectedFrameIdx += 1;
      renderAll();
      setStatus("已新增空白影格。");
    });
    $("psDupFrameBtn").addEventListener("click", () => {
      if (isInheritedEn()) {
        setStatus("請先點擊「+ 建立英文寬版」再複製英文版影格。", true);
        return;
      }
      const grid = activeGrid();
      if (grid.frames.length >= LIMITS.MAX_FRAMES) {
        setStatus(`單一圖案最多 ${LIMITS.MAX_FRAMES} 個影格。`, true);
        return;
      }
      pushUndo();
      grid.frames.splice(state.selectedFrameIdx + 1, 0, [...currentFrame()]);
      state.selectedFrameIdx += 1;
      renderAll();
      setStatus("已複製目前影格。");
    });
    $("psMoveFrameLeftBtn").addEventListener("click", () => {
      if (isInheritedEn() || state.selectedFrameIdx <= 0) return;
      const grid = activeGrid();
      pushUndo();
      const [f] = grid.frames.splice(state.selectedFrameIdx, 1);
      state.selectedFrameIdx -= 1;
      grid.frames.splice(state.selectedFrameIdx, 0, f);
      renderAll();
    });
    $("psMoveFrameRightBtn").addEventListener("click", () => {
      if (isInheritedEn()) return;
      const grid = activeGrid();
      if (state.selectedFrameIdx >= grid.frames.length - 1) return;
      pushUndo();
      const [f] = grid.frames.splice(state.selectedFrameIdx, 1);
      state.selectedFrameIdx += 1;
      grid.frames.splice(state.selectedFrameIdx, 0, f);
      renderAll();
    });
    $("psDelFrameBtn").addEventListener("click", () => {
      if (isInheritedEn()) {
        setStatus("請先點擊「+ 建立英文寬版」再編輯英文版影格。", true);
        return;
      }
      const grid = activeGrid();
      if (grid.frames.length <= 1) {
        setStatus("至少需要保留 1 個影格。", true);
        return;
      }
      pushUndo();
      grid.frames.splice(state.selectedFrameIdx, 1);
      state.selectedFrameIdx = Math.min(state.selectedFrameIdx, grid.frames.length - 1);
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
      state.editVariant = "zh";
      state.selectedFrameIdx = 0;
      state.crtDemoStartMs = 0;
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
      state.editVariant = "zh";
      state.selectedFrameIdx = 0;
      state.crtDemoStartMs = 0;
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
      state.editVariant = "zh";
      state.selectedFrameIdx = 0;
      state.crtDemoStartMs = 0;
      renderAll();
      setStatus(`已刪除「${removed.name}」。`);
    });
    $("psResetPackBtn").addEventListener("click", () => {
      state.pack = deepClone(STARTER_PACK);
      state.selectedItemIdx = 0;
      state.editVariant = "zh";
      state.previewSpace = "zh";
      state.selectedFrameIdx = 0;
      state.crtDemoStartMs = 0;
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
      if (isInheritedEn()) {
        setStatus("請先點擊「+ 建立英文寬版」再調整英文版畫布尺寸。", true);
        return;
      }
      const grid = activeGrid();
      const c = clampInt(newCols, LIMITS.MIN_COLS, LIMITS.MAX_COLS, grid.cols);
      const r = clampInt(newRows, LIMITS.MIN_ROWS, LIMITS.MAX_ROWS, grid.rows);
      if (c * r > LIMITS.MAX_FRAME_CELLS) {
        setStatus(`畫布總格數 ${c}×${r}=${c * r} 超過安全上限 ${LIMITS.MAX_FRAME_CELLS} 格（請調小寬或高，例 96×32、64×64、32×96）。`, true);
        syncItemInputs();
        return;
      }
      if (c === grid.cols && r === grid.rows) return;
      pushUndo();
      grid.cols = c;
      grid.rows = r;
      grid.frames = grid.frames.map((f) => resizeFrame(f, c, r));
      renderAll();
      setStatus(`已調整${state.editVariant === "en" ? "英文寬版" : "注音主版"}畫布為 ${c} × ${r}（原像素已置中保留）。`);
    };
    $("psItemCols").addEventListener("change", () => applyResize($("psItemCols").value, activeGrid().rows));
    $("psItemRows").addEventListener("change", () => applyResize(activeGrid().cols, $("psItemRows").value));
    document.querySelectorAll("[data-grid]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const [c, r] = btn.getAttribute("data-grid").split("x");
        applyResize(c, r);
      });
    });
    document.querySelectorAll("[data-dur]").forEach((btn) => {
      btn.addEventListener("click", () => {
        currentItem().duration_ms = clampInt(btn.getAttribute("data-dur"), LIMITS.MIN_DUR, LIMITS.MAX_DUR, 2400);
        syncItemInputs();
        renderPreviewFrame();
        renderValidation();
        setStatus(`已設定動畫顯示時間為 ${(currentItem().duration_ms / 1000).toFixed(1)} 秒。`);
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
      renderPreviewFrame();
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

    // Skins, Spacebar Ratio & CRT Play
    document.querySelectorAll("[data-prev-space]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.previewSpace = btn.getAttribute("data-prev-space") === "en" ? "en" : "zh";
        state.crtDemoStartMs = 0;
        renderPreviewFrame();
      });
    });
    $("psCrtDemoBtn").addEventListener("click", () => {
      state.crtDemoStartMs = performance.now();
      state.camStartMs = performance.now();
      state.animFrameIdx = 0;
      setStatus(`正在播放 CRT 電視開關機${currentItem().camera ? " ＋ 虛擬攝影機運鏡" : ""}動畫（${(currentItem().duration_ms / 1000).toFixed(1)} 秒）…`);
    });

    // Virtual Camera Controls
    $("psCamEnabled")?.addEventListener("change", () => {
      const it = currentItem();
      const grid = activeGrid();
      if ($("psCamEnabled").checked) {
        const preset = grid.rows > grid.cols * 1.1 ? "top_down" : (grid.cols > grid.rows * 1.8 ? "left_right" : "center_zoom_out");
        it.camera = makeCameraPreset(preset, grid.cols, grid.rows, Math.max(it.duration_ms, 3200));
        state.selectedCamKfIdx = 0;
        state.camStartMs = performance.now();
        setStatus("已啟用虛擬攝影機運鏡！可套用上方範本或拖曳畫布紅框調整鏡頭位置。");
      } else {
        delete it.camera;
        state.camDragMode = false;
        setStatus("已關閉虛擬攝影機運鏡（恢復置中全景顯示）。");
      }
      renderAll();
    });
    $("psCamLoop")?.addEventListener("change", () => {
      const it = currentItem();
      if (!it.camera) return;
      it.camera.loop = $("psCamLoop").checked;
      state.camStartMs = performance.now();
      renderValidation();
    });
    $("psCamDragMode")?.addEventListener("change", () => {
      state.camDragMode = $("psCamDragMode").checked;
      setStatus(state.camDragMode ? "拖曳鏡頭模式：在畫布點擊或拖曳即可移動紅色鏡頭框位置。" : "已切回像素繪圖模式。");
    });
    document.querySelectorAll("[data-cam-preset]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const it = currentItem();
        const grid = activeGrid();
        const preset = btn.getAttribute("data-cam-preset");
        const prevLoop = Boolean(it.camera && it.camera.loop);
        it.camera = makeCameraPreset(preset, grid.cols, grid.rows, Math.max(it.duration_ms, 3200));
        it.camera.loop = prevLoop;
        state.selectedCamKfIdx = 0;
        state.camStartMs = performance.now();
        state.playing = true;
        $("psPlayBtn").textContent = "暫停動畫";
        renderAll();
        setStatus(`已套用運鏡範本「${btn.textContent}」，右側空白鍵液晶已開始即時預覽！`);
      });
    });
    $("psCamAddKfBtn")?.addEventListener("click", () => {
      const it = currentItem();
      if (!it.camera || it.camera.keyframes.length >= LIMITS.MAX_CAM_KF) {
        setStatus(`關鍵影格上限為 ${LIMITS.MAX_CAM_KF} 個。`, true);
        return;
      }
      const last = it.camera.keyframes[it.camera.keyframes.length - 1];
      const nextAt = Math.min(LIMITS.MAX_DUR, last.at_ms + 1000);
      it.camera.keyframes.push({ at_ms: nextAt, cx: 0.5, cy: 0.5, zoom: 1.0 });
      state.selectedCamKfIdx = it.camera.keyframes.length - 1;
      state.camStartMs = performance.now();
      renderAll();
    });
    document.querySelectorAll("[data-skin]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.skin = btn.getAttribute("data-skin");
        document.querySelectorAll("[data-skin]").forEach((b) => b.classList.toggle("active", b === btn));
        const bezel = $("psLcdBezel");
        bezel.className = `ps-lcd-bezel skin-${state.skin}`;
        renderPaletteBar();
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

    async function loadBuiltinServerPack(packName) {
      try {
        setStatus(`正在載入精選圖包（${packName}）…`);
        const resp = await fetch(`./packs/${encodeURIComponent(packName)}.kwpixel.json`, {
          credentials: "same-origin",
          cache: "no-store",
        });
        if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
        const parsed = await resp.json();
        const res = validatePack(parsed);
        if (!res.ok) {
          setStatus(`圖包驗證失敗：${res.errors[0]}`, true);
          return;
        }
        state.pack = parsed;
        state.selectedItemIdx = 0;
        state.editVariant = "zh";
        state.previewSpace = "zh";
        state.selectedFrameIdx = 0;
        state.animFrameIdx = 0;
        state.crtDemoStartMs = 0;
        state.playing = true;
        state.undoStack = [];
        syncPackMetaInputs();
        renderAll();
        setStatus(`已載入「${parsed.title}」（共 ${parsed.items.length} 款、每款 8 影格彩色動畫），可直接切換左側清單與右側注音／英文空白鍵即時檢視！`);
      } catch (err) {
        setStatus(`載入精選圖包失敗：${err.message}`, true);
      }
    }

    const loadHeroBtn = $("psLoadHeroPackBtn");
    if (loadHeroBtn) {
      loadHeroBtn.addEventListener("click", () => loadBuiltinServerPack("catalog-default-v1"));
    }

    const saveCatBtn = $("psSaveToCatalogBtn");
    if (saveCatBtn) {
      saveCatBtn.addEventListener("click", async () => {
        const it = currentItem();
        if (!it) return;
        setStatus(`正在將「${it.name}」存回 D1 像素動畫資料庫…`);
        try {
          const resp = await fetch("/api/admin/pixel-catalog/bulk-upsert", {
            method: "POST",
            credentials: "same-origin",
            headers: { "content-type": "application/json" },
            body: JSON.stringify({ overwrite_selection: false, items: [{ item: it }] }),
          });
          const data = await resp.json().catch(() => ({}));
          if (!resp.ok || !data.ok) throw new Error(data.error || `HTTP ${resp.status}`);
          setStatus(`已將「${it.name}」即時存回 D1 動畫資料庫（既有入版勾選狀態保留）！`);
        } catch (err) {
          setStatus(`存回動畫資料庫失敗：${err.message}`, true);
        }
      });
    }

    $("psImportBtn").addEventListener("click", () => $("psImportInput").click());
    $("psImportInput").addEventListener("change", async (e) => {
      const file = e.target.files && e.target.files[0];
      e.target.value = "";
      if (!file) return;
      if (file.size > LIMITS.MAX_BYTES) {
        setStatus("匯入失敗：檔案超過 1 MB 安全上限。", true);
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
        state.editVariant = "zh";
        state.previewSpace = "zh";
        state.selectedFrameIdx = 0;
        state.crtDemoStartMs = 0;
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
  const qParams = new URLSearchParams(window.location.search);
  const initialPackParam = qParams.get("pack");
  const initialCatalogItem = qParams.get("catalog_item");
  if (initialPackParam === "hero-pop-v1" || initialPackParam === "catalog-default-v1") {
    const heroBtn = $("psLoadHeroPackBtn");
    if (heroBtn) heroBtn.click();
  } else if (initialPackParam === "catalog-selected" || initialPackParam === "catalog-tiers") {
    const tiersRaw = (qParams.get("tiers") || "").split(",").map((s) => s.trim()).filter((s) => s === "safe" || s === "warn" || s === "risk");
    const reqBody = initialPackParam === "catalog-tiers" && tiersRaw.length > 0
      ? {
          pack_id: `catalog-${tiersRaw.join("-")}-v1`,
          version: "1.0.0",
          title: `依分類打包（${tiersRaw.map((t) => t === "safe" ? "安全" : t === "warn" ? "警告" : "風險").join("＋")}）`,
          safety_tiers: tiersRaw,
        }
      : { pack_id: "selected-release-v1", version: "1.0.0", title: "已勾選入版像素動畫包" };
    fetch("/api/admin/pixel-catalog/build-pack", {
      method: "POST",
      credentials: "same-origin",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(reqBody),
    })
      .then((r) => r.json())
      .then((data) => {
        if (data && data.ok && data.pack) {
          state.pack = data.pack;
          state.selectedItemIdx = 0;
          state.editVariant = "zh";
          state.previewSpace = "zh";
          state.selectedFrameIdx = 0;
          state.animFrameIdx = 0;
          state.playing = true;
          syncPackMetaInputs();
          renderAll();
          setStatus(`已從 D1 載入 ${data.item_count} 款動畫（${(data.size_bytes / 1024).toFixed(1)} KB / 1 MB）！`);
        }
      })
      .catch(() => {});
  } else if (initialCatalogItem) {
    fetch("/api/admin/pixel-catalog", { credentials: "same-origin", cache: "no-store" })
      .then((r) => r.json())
      .then((data) => {
        if (!data || !data.ok || !Array.isArray(data.items)) return;
        const found = data.items.find((x) => x.item_id === initialCatalogItem);
        if (!found || !found.item) return;
        state.pack = {
          schema: "kw-pixel-v1",
          pack_id: "catalog-edit-v1",
          version: "1.0.0",
          title: `編輯中：${found.name}`,
          description: "來自 D1 像素動畫資料庫，修改後點上方「存回動畫資料庫」即可同步回雲端。",
          author: "Keyboard-Wander",
          license: "MIT",
          default_grid: { cols: found.item.cols, rows: found.item.rows },
          items: [found.item],
        };
        state.selectedItemIdx = 0;
        state.editVariant = "zh";
        state.previewSpace = "zh";
        state.selectedFrameIdx = 0;
        state.animFrameIdx = 0;
        state.playing = true;
        syncPackMetaInputs();
        renderAll();
        setStatus(`已從 D1 資料庫載入「${found.name}」，調整完可按「💾 存回動畫資料庫」直接儲存！`);
      })
      .catch(() => {});
  }
  refreshR2PacksList();
  updateClock();
  setInterval(updateClock, 15000);
  requestAnimationFrame(tick);
})();
