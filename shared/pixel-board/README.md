# Keyboard-Wander Pixel Board (`kw-pixel-v1`)

Declarative monochrome LCD pixel-art animation pack format inspired by classic Casio digital watches and Yijing (易經) dot-matrix motifs.

## Design & Security Constitution

1. **Zero Executable Code**: `.kwpixel.json` files are pure declarative JSON containing `.` (pixel off) and `#` (pixel on) character rows.
2. **Hard Resource Bounds** (enforced by both Admin Studio and future Android `:pixel-board` / iOS parsers):
   - Max file size: **`256 KiB`** (`262,144` bytes)
   - Max items per pack: **`200`**
   - Grid dimensions per item: **`3..32` cols × `3..12` rows**
   - Frames per item: **`1..16`**, FPS **`1..12`**, Duration **`600..5000` ms**
   - Triggers per item: **`1..16`**, each `1..16` chars
3. **Zero-PII & Air-Gap Compliance**:
   - Keyboard process (`:ime`) performs **in-memory suffix/word matching only** on committed text — zero disk writes, zero logging, zero telemetry, zero network calls.
   - Strictly disabled in Password fields, Financial Armor, BFU Direct Boot, and Manual Incognito modes.
4. **Lowest-Coupling Integration Seams (Phase 2)**:
   - `:pixel-board`: standalone zero-dependency Android library module (added to Gate 4C1 bytecode scan).
   - `:ipc-contract`: 1 boolean pref (`pixelBoardEnabled = false` by default).
   - `:ime`: ~15-line host hook mounting `PixelBoardOverlayView` above keyboard + single `onCommitted(text, blocked)` call.
   - `:app-settings`: standalone `PixelBoardSettingsSection.kt` card (toggle + local `.kwpixel.json` SAF import + future R2 signed pack updates).

## Files

- `kw-pixel-v1.schema.json`: Canonical JSON Schema (`draft/2020-12`).
- `packs/classic-v1.kwpixel.json`: Built-in 10-item starter pack (Heartbeat, Yijing 乾坤 / 地天泰, Coffee, Cheers, Cake, Star, Lantern, Smile Wink, Rain Umbrella).
- `admin-console/public/pixel-studio.{html,css,js}`: Admin-only interactive Casio LCD pixel studio (behind Cloudflare Zero Trust Access; reusable in `web-site/` whenever opened publicly).
