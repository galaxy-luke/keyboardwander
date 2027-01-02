# Keyboard-Wander Pixel Board (`kw-pixel-v1`)

Declarative monochrome LCD pixel-art animation pack format inspired by classic Casio digital watches and Yijing (易經) dot-matrix motifs.

## Design & Security Constitution

1. **Zero Executable Code**: `.kwpixel.json` files are pure declarative JSON containing `.` (pixel off) and `#` (pixel on) character rows.
2. **Hard Resource Bounds** (enforced by Admin Studio, Worker upload API, canonical JSON Schema, and Android `:pixel-board` parser):
   - Max file size: **`1 MiB`** (`1,048,576` bytes)
   - Max items per pack: **`200`**
   - Grid dimensions per item: **`3..96` cols × `3..96` rows** (`cols * rows <= 4,096` cells per frame)
   - Frames per item: **`1..16`**, FPS **`1..12`**, Duration **`600..60000` ms**
   - Triggers per item: **`1..16`**, each `1..16` chars
3. **Zero-PII & Air-Gap Compliance**:
   - Keyboard process (`:ime`) performs **in-memory suffix/word matching only** on committed text — zero disk writes, zero logging, zero telemetry, zero network calls.
   - Strictly disabled in Password fields, Financial Armor, BFU Direct Boot, and Manual Incognito modes.
4. **Lowest-Coupling Integration Seams (Phase 2)**:
   - `:pixel-board`: standalone zero-dependency Android library module (added to Gate 4C1 bytecode scan).
   - `:ipc-contract`: 1 boolean pref (`pixelBoardEnabled = false` by default).
   - `:ime`: thin host hook rendering `PixelBoardRenderer` inside `TopToolbarView` + single `onCommitted(text, blocked)` call.
   - `:app-settings`: standalone `PixelBoardSettingsSection.kt` card (toggle + local `.kwpixel.json` SAF import + future R2 signed pack updates).

- **Developer-Mode Hidden Rollout**:
  - `pixelBoardDevUnlocked = false`, `pixelBoardEnabled = false` by default (`:ipc-contract`).
  - Hidden in Settings until unlocked by entering **`*7533967#`** on the numeric/symbol keypad (re-entering toggles ON/OFF and deletes the preceding `*7533967` chars).
  - Cloud `pixel_pack` push checks (`ManifestUpdater.fetchAndInspectManifest(..., includePixelPacks = true)`) are strictly gated behind `pixelBoardDevUnlocked && pixelBoardEnabled`.
- **Files**:
  - `kw-pixel-v1.schema.json`: Canonical JSON Schema (`draft/2020-12`).
  - `packs/safe-v1.kwpixel.json`: Default IP-safe 43-item dual-width bundled pack (100% original/public-domain, zero `warn`/`risk` items), mirrored into `android-app/pixel-board/src/main/assets/pixel-board/safe-v1.kwpixel.json`.
  - *(Legacy `classic-v1.kwpixel.json` containing `zelda_triforce` has been removed from the public repository per `AGENTS.md` §4.)*
  - `admin-console/public/pixel-studio.{html,css,js}`: Admin-only interactive Casio LCD pixel studio with R2 upload + Manifest draft handoff (`POST /api/admin/pixel-pack`).
  - `android-app/pixel-board/`: Standalone zero-dependency Android library module (scanned by Gate 4C1).
