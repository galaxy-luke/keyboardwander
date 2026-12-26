package com.keyboardwander.pixelboard

import org.json.JSONArray
import org.json.JSONObject

/**
 * Strict bounded parser for declarative `kw-pixel-v1` packs.
 * Enforces full parity with `shared/pixel-board/kw-pixel-v1.schema.json`:
 * zero executable code, `additionalProperties: false`, strict types/bounds/enums, unique triggers.
 */
object PixelPackParser {

    private val PACK_ID_REGEX = Regex("^[a-z0-9][a-z0-9-]{1,47}$")
    private val SEMVER_REGEX = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+$")
    private val ITEM_ID_REGEX = Regex("^[a-z0-9_]{1,48}$")
    private val ALLOWED_CATEGORIES = setOf("greeting", "festival", "yijing", "mood", "food", "custom")
    private val ALLOWED_STYLES = setOf("lcd_square", "lcd_round", "matrix_dot")
    private val ALLOWED_ROOT_KEYS = setOf(
        "schema", "pack_id", "version", "title", "description", "author", "license", "default_grid", "items",
    )
    private val ALLOWED_GRID_KEYS = setOf("cols", "rows")
    private val ALLOWED_VARIANT_KEYS = setOf("cols", "rows", "frames")
    private val ALLOWED_CAMERA_KEYS = setOf("loop", "keyframes")
    private val ALLOWED_CAMERA_KF_KEYS = setOf("at_ms", "cx", "cy", "zoom")
    private val ALLOWED_ITEM_KEYS = setOf(
        "id", "name", "category", "triggers", "cols", "rows", "fps", "duration_ms", "loop", "pixel_style", "palette", "frames", "camera", "en_variant",
    )

    data class ParseResult(
        val pack: PixelPack?,
        val error: String? = null,
    )

    fun parse(rawJson: String): ParseResult {
        val bytes = rawJson.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return ParseResult(null, "空白像素圖包")
        if (bytes.size > PixelBoardLimits.MAX_PACK_BYTES) {
            return ParseResult(null, "像素圖包超過 256 KiB 安全上限 (${bytes.size} B)")
        }

        val root = try {
            JSONObject(rawJson)
        } catch (t: Throwable) {
            return ParseResult(null, "JSON 格式無效：${t.message}")
        }

        findUnexpectedKey(root, ALLOWED_ROOT_KEYS)?.let {
            return ParseResult(null, "根物件含未允許欄位：'$it'")
        }

        val schema = requireString(root, "schema") ?: return ParseResult(null, "缺少 schema 字串")
        if (schema != PixelBoardLimits.SCHEMA_VERSION) {
            return ParseResult(null, "不支援的 schema：'$schema'（需要 ${PixelBoardLimits.SCHEMA_VERSION}）")
        }

        val packId = requireString(root, "pack_id") ?: return ParseResult(null, "缺少 pack_id")
        if (packId != packId.trim() || !PACK_ID_REGEX.matches(packId)) {
            return ParseResult(null, "pack_id 格式無效：'$packId'")
        }

        val version = requireString(root, "version") ?: return ParseResult(null, "缺少 version")
        if (version != version.trim() || !SEMVER_REGEX.matches(version)) {
            return ParseResult(null, "version 格式無效（需為 SemVer x.y.z）：'$version'")
        }

        val title = requireString(root, "title") ?: return ParseResult(null, "缺少 title")
        if (title != title.trim() || title.isEmpty() || title.length > 64) {
            return ParseResult(null, "title 長度需為 1..64 字元且不可含前後空白")
        }

        val description = optionalString(root, "description", 200)
            ?: return ParseResult(null, "description 型別或長度無效（上限 200）")
        val author = optionalString(root, "author", 48)
            ?: return ParseResult(null, "author 型別或長度無效（上限 48）")
        val license = optionalString(root, "license", 48)
            ?: return ParseResult(null, "license 型別或長度無效（上限 48）")

        if (root.has("default_grid")) {
            val grid = root.optJSONObject("default_grid")
                ?: return ParseResult(null, "default_grid 必須為物件")
            findUnexpectedKey(grid, ALLOWED_GRID_KEYS)?.let {
                return ParseResult(null, "default_grid 含未允許欄位：'$it'")
            }
            val gc = requireStrictInt(grid, "cols") ?: return ParseResult(null, "default_grid.cols 必須為整數")
            val gr = requireStrictInt(grid, "rows") ?: return ParseResult(null, "default_grid.rows 必須為整數")
            if (gc !in PixelBoardLimits.MIN_COLS..PixelBoardLimits.MAX_COLS ||
                gr !in PixelBoardLimits.MIN_ROWS..PixelBoardLimits.MAX_ROWS ||
                gc.toLong() * gr.toLong() > PixelBoardLimits.MAX_FRAME_CELLS
            ) {
                return ParseResult(null, "default_grid 尺寸超界：${gc}x$gr（上限 96x96 且總格數 <= ${PixelBoardLimits.MAX_FRAME_CELLS}）")
            }
        }

        val itemsArr = root.optJSONArray("items")
            ?: return ParseResult(null, "缺少 items 陣列")
        if (itemsArr.length() == 0 || itemsArr.length() > PixelBoardLimits.MAX_ITEMS) {
            return ParseResult(null, "items 數量需為 1..${PixelBoardLimits.MAX_ITEMS}")
        }

        val items = ArrayList<PixelItem>(itemsArr.length())
        val seenIds = HashSet<String>(itemsArr.length())
        for (i in 0 until itemsArr.length()) {
            val obj = itemsArr.optJSONObject(i)
                ?: return ParseResult(null, "items[$i] 必須為物件")
            val parsedItem = parseItem(i, obj)
            if (parsedItem.second != null) return ParseResult(null, parsedItem.second)
            val item = parsedItem.first!!
            if (!seenIds.add(item.id)) {
                return ParseResult(null, "重複的圖案 id：'${item.id}'")
            }
            items.add(item)
        }

        return ParseResult(
            pack = PixelPack(
                packId = packId,
                version = version,
                title = title,
                description = description,
                author = author,
                license = license,
                items = items,
            ),
        )
    }

    private fun parseItem(index: Int, obj: JSONObject): Pair<PixelItem?, String?> {
        findUnexpectedKey(obj, ALLOWED_ITEM_KEYS)?.let {
            return null to "items[$index] 含未允許欄位：'$it'"
        }

        val id = requireString(obj, "id") ?: return null to "items[$index] 缺少 id"
        if (id != id.trim() || !ITEM_ID_REGEX.matches(id)) return null to "items[$index].id 格式無效：'$id'"

        val name = requireString(obj, "name") ?: return null to "items[$index] 缺少 name"
        if (name != name.trim() || name.isEmpty() || name.length > 48) return null to "items[$index].name 長度無效或含前後空白"

        val category = if (obj.has("category")) {
            val cat = requireString(obj, "category")
                ?: return null to "items[$index].category 必須為字串"
            if (cat !in ALLOWED_CATEGORIES) {
                return null to "items[$index].category 不支援：'$cat'"
            }
            cat
        } else {
            "custom"
        }

        val cols = requireStrictInt(obj, "cols") ?: return null to "items[$index].cols 必須為整數"
        val rows = requireStrictInt(obj, "rows") ?: return null to "items[$index].rows 必須為整數"
        if (cols !in PixelBoardLimits.MIN_COLS..PixelBoardLimits.MAX_COLS ||
            rows !in PixelBoardLimits.MIN_ROWS..PixelBoardLimits.MAX_ROWS ||
            cols.toLong() * rows.toLong() > PixelBoardLimits.MAX_FRAME_CELLS
        ) {
            return null to "items[$index] 尺寸超界：${cols}x$rows（上限 96x96 且總格數 <= ${PixelBoardLimits.MAX_FRAME_CELLS}）"
        }

        val fps = if (obj.has("fps")) {
            val v = requireStrictInt(obj, "fps") ?: return null to "items[$index].fps 必須為整數"
            if (v !in PixelBoardLimits.MIN_FPS..PixelBoardLimits.MAX_FPS) {
                return null to "items[$index].fps 超界：$v（允許 ${PixelBoardLimits.MIN_FPS}..${PixelBoardLimits.MAX_FPS}）"
            }
            v
        } else {
            4
        }

        val durationMs = if (obj.has("duration_ms")) {
            val v = requireStrictInt(obj, "duration_ms")
                ?: return null to "items[$index].duration_ms 必須為整數"
            if (v !in PixelBoardLimits.MIN_DURATION_MS..PixelBoardLimits.MAX_DURATION_MS) {
                return null to "items[$index].duration_ms 超界：$v（允許 ${PixelBoardLimits.MIN_DURATION_MS}..${PixelBoardLimits.MAX_DURATION_MS}）"
            }
            v
        } else {
            2200
        }

        val loop = if (obj.has("loop")) {
            val raw = obj.opt("loop")
            if (raw !is Boolean) return null to "items[$index].loop 必須為布林值"
            raw
        } else {
            true
        }

        val style = if (obj.has("pixel_style")) {
            val raw = requireString(obj, "pixel_style")
                ?: return null to "items[$index].pixel_style 必須為字串"
            if (raw !in ALLOWED_STYLES) {
                return null to "items[$index].pixel_style 不支援：'$raw'"
            }
            PixelRenderStyle.fromJson(raw)
        } else {
            PixelRenderStyle.LCD_SQUARE
        }

        val trigArr = obj.optJSONArray("triggers") ?: return null to "items[$index] 缺少 triggers"
        val triggers = parseTriggers(index, trigArr)
        if (triggers.second != null) return null to triggers.second

        val palette: Map<Char, Int> = if (obj.has("palette")) {
            val palObj = obj.optJSONObject("palette")
                ?: return null to "items[$index].palette 必須為物件"
            val palPair = parsePalette(index, palObj)
            if (palPair.second != null) return null to palPair.second
            palPair.first!!
        } else {
            emptyMap()
        }

        val framesArr = obj.optJSONArray("frames") ?: return null to "items[$index] 缺少 frames"
        val framesPair = parseFrames("items[$index]", framesArr, cols, rows, palette.keys)
        if (framesPair.second != null) return null to framesPair.second

        val camera = if (obj.has("camera")) {
            val camObj = obj.optJSONObject("camera")
                ?: return null to "items[$index].camera 必須為物件"
            val camPair = parseCamera(index, camObj)
            if (camPair.second != null) return null to camPair.second
            camPair.first
        } else {
            null
        }

        val enVariant = if (obj.has("en_variant")) {
            val evObj = obj.optJSONObject("en_variant")
                ?: return null to "items[$index].en_variant 必須為物件"
            findUnexpectedKey(evObj, ALLOWED_VARIANT_KEYS)?.let {
                return null to "items[$index].en_variant 含未允許欄位：'$it'"
            }
            val evCols = requireStrictInt(evObj, "cols")
                ?: return null to "items[$index].en_variant.cols 必須為整數"
            val evRows = requireStrictInt(evObj, "rows")
                ?: return null to "items[$index].en_variant.rows 必須為整數"
            if (evCols !in PixelBoardLimits.MIN_COLS..PixelBoardLimits.MAX_COLS ||
                evRows !in PixelBoardLimits.MIN_ROWS..PixelBoardLimits.MAX_ROWS ||
                evCols.toLong() * evRows.toLong() > PixelBoardLimits.MAX_FRAME_CELLS
            ) {
                return null to "items[$index].en_variant 尺寸超界：${evCols}x$evRows（上限 96x96 且總格數 <= ${PixelBoardLimits.MAX_FRAME_CELLS}）"
            }
            val evFramesArr = evObj.optJSONArray("frames")
                ?: return null to "items[$index].en_variant 缺少 frames"
            val evFramesPair = parseFrames("items[$index].en_variant", evFramesArr, evCols, evRows, palette.keys)
            if (evFramesPair.second != null) return null to evFramesPair.second
            PixelGridVariant(cols = evCols, rows = evRows, frames = evFramesPair.first!!)
        } else {
            null
        }

        return PixelItem(
            id = id,
            name = name,
            category = category,
            triggers = triggers.first!!,
            cols = cols,
            rows = rows,
            fps = fps,
            durationMs = durationMs,
            loop = loop,
            style = style,
            frames = framesPair.first!!,
            enVariant = enVariant,
            camera = camera,
            palette = palette,
        ) to null
    }

    private fun parsePalette(index: Int, obj: JSONObject): Pair<Map<Char, Int>?, String?> {
        val keys = obj.keys()
        val out = LinkedHashMap<Char, Int>()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.length != 1 || !PixelColor256.isValidPaletteSymbol(k[0])) {
                return null to "items[$index].palette 符號 '$k' 無效（須為單一 ASCII 符號且不可為 '.' 或 '#'）"
            }
            val colorIdx = requireStrictInt(obj, k)
                ?: return null to "items[$index].palette['$k'] 必須為 0..255 整數色碼"
            if (colorIdx !in PixelColor256.MIN_INDEX..PixelColor256.MAX_INDEX) {
                return null to "items[$index].palette['$k'] 色碼 $colorIdx 超界（允許 0..255）"
            }
            out[k[0]] = colorIdx
            if (out.size > PixelBoardLimits.MAX_PALETTE_COLORS) {
                return null to "items[$index].palette 超過上限 ${PixelBoardLimits.MAX_PALETTE_COLORS} 色"
            }
        }
        if (out.isEmpty()) {
            return null to "items[$index].palette 不可為空物件（單色圖案請省略 palette）"
        }
        return out to null
    }

    private fun parseCamera(index: Int, obj: JSONObject): Pair<PixelCameraSpec?, String?> {
        findUnexpectedKey(obj, ALLOWED_CAMERA_KEYS)?.let {
            return null to "items[$index].camera 含未允許欄位：'$it'"
        }
        val camLoop = if (obj.has("loop")) {
            val raw = obj.opt("loop")
            if (raw !is Boolean) return null to "items[$index].camera.loop 必須為布林值"
            raw
        } else {
            false
        }
        val kfArr = obj.optJSONArray("keyframes")
            ?: return null to "items[$index].camera 缺少 keyframes 陣列"
        if (kfArr.length() < PixelBoardLimits.MIN_CAMERA_KEYFRAMES ||
            kfArr.length() > PixelBoardLimits.MAX_CAMERA_KEYFRAMES
        ) {
            return null to "items[$index].camera.keyframes 數量需為 ${PixelBoardLimits.MIN_CAMERA_KEYFRAMES}..${PixelBoardLimits.MAX_CAMERA_KEYFRAMES}"
        }
        val kfs = ArrayList<PixelCameraKeyframe>(kfArr.length())
        var prevAt = -1
        for (ki in 0 until kfArr.length()) {
            val kfObj = kfArr.optJSONObject(ki)
                ?: return null to "items[$index].camera.keyframes[$ki] 必須為物件"
            findUnexpectedKey(kfObj, ALLOWED_CAMERA_KF_KEYS)?.let {
                return null to "items[$index].camera.keyframes[$ki] 含未允許欄位：'$it'"
            }
            val atMs = requireStrictInt(kfObj, "at_ms")
                ?: return null to "items[$index].camera.keyframes[$ki].at_ms 必須為整數"
            if (atMs !in 0..PixelBoardLimits.MAX_DURATION_MS || atMs < prevAt) {
                return null to "items[$index].camera.keyframes[$ki].at_ms 需遞增且介於 0..${PixelBoardLimits.MAX_DURATION_MS}"
            }
            prevAt = atMs
            val cx = requireStrictFloat(kfObj, "cx")
                ?: return null to "items[$index].camera.keyframes[$ki].cx 必須為數值"
            val cy = requireStrictFloat(kfObj, "cy")
                ?: return null to "items[$index].camera.keyframes[$ki].cy 必須為數值"
            val zoom = requireStrictFloat(kfObj, "zoom")
                ?: return null to "items[$index].camera.keyframes[$ki].zoom 必須為數值"
            if (cx !in 0f..1f || cy !in 0f..1f ||
                zoom !in PixelBoardLimits.MIN_CAMERA_ZOOM..PixelBoardLimits.MAX_CAMERA_ZOOM
            ) {
                return null to "items[$index].camera.keyframes[$ki] 座標/倍率超界"
            }
            kfs.add(PixelCameraKeyframe(atMs = atMs, cx = cx, cy = cy, zoom = zoom))
        }
        return PixelCameraSpec(loop = camLoop, keyframes = kfs) to null
    }

    private fun parseFrames(
        pathPrefix: String,
        framesArr: JSONArray,
        cols: Int,
        rows: Int,
        paletteKeys: Set<Char>,
    ): Pair<List<PixelFrame>?, String?> {
        if (framesArr.length() == 0 || framesArr.length() > PixelBoardLimits.MAX_FRAMES) {
            return null to "$pathPrefix.frames 數量需為 1..${PixelBoardLimits.MAX_FRAMES}"
        }
        val frames = ArrayList<PixelFrame>(framesArr.length())
        for (fi in 0 until framesArr.length()) {
            val rowArr = framesArr.optJSONArray(fi)
                ?: return null to "$pathPrefix.frames[$fi] 必須為字串陣列"
            if (rowArr.length() != rows) {
                return null to "$pathPrefix.frames[$fi] 列數 ${rowArr.length()} != $rows"
            }
            val rowStrings = ArrayList<String>(rows)
            for (ri in 0 until rows) {
                val rawRow = rowArr.opt(ri)
                if (rawRow !is String) {
                    return null to "$pathPrefix.frames[$fi][$ri] 必須為字串"
                }
                if (rawRow.length != cols) {
                    return null to "$pathPrefix.frames[$fi][$ri] 欄數 ${rawRow.length} != $cols"
                }
                for (ch in rawRow) {
                    if (ch != '.' && ch != '#' && ch !in paletteKeys) {
                        return null to "$pathPrefix.frames[$fi][$ri] 含未定義字元 '$ch'"
                    }
                }
                rowStrings.add(rawRow)
            }
            frames.add(PixelFrame(rowStrings))
        }
        return frames to null
    }

    private fun parseTriggers(index: Int, arr: JSONArray): Pair<List<String>?, String?> {
        if (arr.length() == 0 || arr.length() > PixelBoardLimits.MAX_TRIGGERS) {
            return null to "items[$index].triggers 數量需為 1..${PixelBoardLimits.MAX_TRIGGERS}"
        }
        val out = ArrayList<String>(arr.length())
        val seen = HashSet<String>(arr.length())
        for (ti in 0 until arr.length()) {
            val raw = arr.opt(ti)
            if (raw !is String) return null to "items[$index].triggers[$ti] 必須為字串"
            if (raw != raw.trim() || raw.isEmpty() || raw.length > PixelBoardLimits.MAX_TRIGGER_LEN) {
                return null to "items[$index].triggers[$ti] 長度需為 1..${PixelBoardLimits.MAX_TRIGGER_LEN} 且不可含前後空白"
            }
            if (!seen.add(raw)) {
                return null to "items[$index].triggers 含重複項目：'$raw'"
            }
            out.add(raw)
        }
        return out to null
    }

    private fun findUnexpectedKey(obj: JSONObject, allowed: Set<String>): String? {
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k !in allowed) return k
        }
        return null
    }

    private fun requireString(obj: JSONObject, key: String): String? {
        if (!obj.has(key)) return null
        val v = obj.opt(key)
        return v as? String
    }

    private fun optionalString(obj: JSONObject, key: String, maxLen: Int): String? {
        if (!obj.has(key)) return ""
        val v = obj.opt(key) as? String ?: return null
        return if (v.length <= maxLen) v else null
    }

    private fun requireStrictInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key)) return null
        val v = obj.opt(key)
        return when (v) {
            is Int -> v
            is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else null
            else -> null
        }
    }

    private fun requireStrictFloat(obj: JSONObject, key: String): Float? {
        if (!obj.has(key)) return null
        val v = obj.opt(key)
        if (v is Number) {
            val d = v.toDouble()
            if (d.isFinite()) return d.toFloat()
        }
        return null
    }
}
