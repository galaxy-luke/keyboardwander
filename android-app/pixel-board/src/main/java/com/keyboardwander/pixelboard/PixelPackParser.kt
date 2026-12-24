package com.keyboardwander.pixelboard

import org.json.JSONArray
import org.json.JSONObject

/**
 * Strict bounded parser for declarative `kw-pixel-v1` packs.
 * Zero executable code, rejects oversized files, out-of-bounds grids, and invalid characters.
 */
object PixelPackParser {

    private val PACK_ID_REGEX = Regex("^[a-z0-9][a-z0-9-]{1,47}$")
    private val SEMVER_REGEX = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+$")
    private val ITEM_ID_REGEX = Regex("^[a-z0-9_]{1,48}$")
    private val ALLOWED_CATEGORIES = setOf("greeting", "festival", "yijing", "mood", "food", "custom")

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

        val schema = root.optString("schema", "")
        if (schema != PixelBoardLimits.SCHEMA_VERSION) {
            return ParseResult(null, "不支援的 schema：'$schema'（需要 ${PixelBoardLimits.SCHEMA_VERSION}）")
        }

        val packId = root.optString("pack_id", "").trim()
        if (!PACK_ID_REGEX.matches(packId)) {
            return ParseResult(null, "pack_id 格式無效：'$packId'")
        }

        val version = root.optString("version", "").trim()
        if (!SEMVER_REGEX.matches(version)) {
            return ParseResult(null, "version 格式無效（需為 SemVer x.y.z）：'$version'")
        }

        val title = root.optString("title", "").trim()
        if (title.isEmpty() || title.length > 64) {
            return ParseResult(null, "title 長度需為 1..64 字元")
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
                description = root.optString("description", "").take(200),
                author = root.optString("author", "").take(48),
                license = root.optString("license", "").take(48),
                items = items,
            ),
        )
    }

    private fun parseItem(index: Int, obj: JSONObject): Pair<PixelItem?, String?> {
        val id = obj.optString("id", "").trim()
        if (!ITEM_ID_REGEX.matches(id)) return null to "items[$index].id 格式無效：'$id'"

        val name = obj.optString("name", "").trim()
        if (name.isEmpty() || name.length > 48) return null to "items[$index].name 長度無效"

        val category = obj.optString("category", "custom").trim().let {
            if (it in ALLOWED_CATEGORIES) it else "custom"
        }

        val cols = obj.optInt("cols", -1)
        val rows = obj.optInt("rows", -1)
        if (cols !in PixelBoardLimits.MIN_COLS..PixelBoardLimits.MAX_COLS ||
            rows !in PixelBoardLimits.MIN_ROWS..PixelBoardLimits.MAX_ROWS
        ) {
            return null to "items[$index] 尺寸超界：${cols}x$rows"
        }

        val fps = obj.optInt("fps", 4).coerceIn(PixelBoardLimits.MIN_FPS, PixelBoardLimits.MAX_FPS)
        val durationMs = obj.optInt("duration_ms", 2200)
            .coerceIn(PixelBoardLimits.MIN_DURATION_MS, PixelBoardLimits.MAX_DURATION_MS)
        val loop = obj.optBoolean("loop", true)
        val style = PixelRenderStyle.fromJson(obj.optString("pixel_style", "lcd_square"))

        val trigArr = obj.optJSONArray("triggers") ?: return null to "items[$index] 缺少 triggers"
        val triggers = parseTriggers(index, trigArr)
        if (triggers.second != null) return null to triggers.second

        val framesArr = obj.optJSONArray("frames") ?: return null to "items[$index] 缺少 frames"
        if (framesArr.length() == 0 || framesArr.length() > PixelBoardLimits.MAX_FRAMES) {
            return null to "items[$index].frames 數量需為 1..${PixelBoardLimits.MAX_FRAMES}"
        }

        val frames = ArrayList<PixelFrame>(framesArr.length())
        for (fi in 0 until framesArr.length()) {
            val rowArr = framesArr.optJSONArray(fi)
                ?: return null to "items[$index].frames[$fi] 必須為字串陣列"
            if (rowArr.length() != rows) {
                return null to "items[$index].frames[$fi] 列數 ${rowArr.length()} != $rows"
            }
            val rowStrings = ArrayList<String>(rows)
            for (ri in 0 until rows) {
                val row = rowArr.optString(ri, "")
                if (row.length != cols) {
                    return null to "items[$index].frames[$fi][$ri] 欄數 ${row.length} != $cols"
                }
                for (ch in row) {
                    if (ch != '.' && ch != '#') {
                        return null to "items[$index].frames[$fi][$ri] 含非法字元 '$ch'"
                    }
                }
                rowStrings.add(row)
            }
            frames.add(PixelFrame(rowStrings))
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
            frames = frames,
        ) to null
    }

    private fun parseTriggers(index: Int, arr: JSONArray): Pair<List<String>?, String?> {
        if (arr.length() == 0 || arr.length() > PixelBoardLimits.MAX_TRIGGERS) {
            return null to "items[$index].triggers 數量需為 1..${PixelBoardLimits.MAX_TRIGGERS}"
        }
        val out = ArrayList<String>(arr.length())
        val seen = HashSet<String>(arr.length())
        for (ti in 0 until arr.length()) {
            val t = arr.optString(ti, "").trim()
            if (t.isEmpty() || t.length > PixelBoardLimits.MAX_TRIGGER_LEN) {
                return null to "items[$index].triggers[$ti] 長度需為 1..${PixelBoardLimits.MAX_TRIGGER_LEN}"
            }
            val norm = t.lowercase()
            if (seen.add(norm)) {
                out.add(t)
            }
        }
        return if (out.isEmpty()) null to "items[$index].triggers 為空" else out to null
    }
}
