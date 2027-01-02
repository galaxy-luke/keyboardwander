package com.keyboardwander.pixelboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PixelBoardCoreTest {

    @Test
    fun starterAssetContainsExactFortyThreeSafeItemsAndMatchesSharedSource() {
        val asset = File("src/main/assets/${PixelBoardLimits.BUILTIN_ASSET_PATH}")
        assertTrue("Starter safe asset missing at ${asset.absolutePath}", asset.isFile)
        val shared = File("../../shared/pixel-board/packs/safe-v1.kwpixel.json")
        assertTrue("Shared safe pack missing at ${shared.absolutePath}", shared.isFile)
        assertEquals("Android asset drifted from shared safe pack", shared.readText(Charsets.UTF_8), asset.readText(Charsets.UTF_8))
        val parsed = PixelPackParser.parse(asset.readText(Charsets.UTF_8))
        assertNull(parsed.error, parsed.error)
        val pack = parsed.pack!!
        assertEquals(43, pack.items.size)
        assertEquals("safe-v1", pack.packId)
        assertEquals("1.6.0", pack.version)
        val seenTriggers = HashMap<String, String>()
        for (item in pack.items) {
            assertTrue("Too many triggers on ${item.id}: ${item.triggers.size}", item.triggers.size in 1..PixelBoardLimits.MAX_TRIGGERS)
            for (t in item.triggers) {
                assertTrue("Trigger too long on ${item.id}: '$t'", t.length in 1..PixelBoardLimits.MAX_TRIGGER_LEN)
                val prev = seenTriggers.put(t.lowercase(), item.id)
                assertNull("Duplicate trigger '$t' across $prev and ${item.id}", prev)
            }
        }
        val matcher = PixelTriggerMatcher(pack.items)
        val multilingualSamples = listOf(
            "大好き" to "beating_heart",
            "사랑해" to "beating_heart",
            "trà sữa" to "bubble_tea",
            "ชานมไข่มุก" to "bubble_tea",
            "ayam goreng" to "fried_chicken",
            "mahal" to "beating_heart",
            "ချစ်တယ်" to "beating_heart",
            "ស្រឡាញ់" to "beating_heart",
            "ເບຍ" to "taiwan_beer",
            "小馬" to "loka_white_horse",
            "樂咖馬" to "loka_white_horse",
            "小白馬" to "loka_white_horse",
            "小马" to "loka_white_horse",
            "小白马" to "loka_white_horse",
            "pony" to "loka_white_horse",
            "white horse" to "loka_white_horse",
            "ポニー" to "loka_white_horse",
            "백마" to "loka_white_horse",
            "ngựa trắng" to "loka_white_horse",
            "ม้าขาว" to "loka_white_horse",
            "kuda putih" to "loka_white_horse",
            "puting kabayo" to "loka_white_horse",
            "မြင်းဖြူ" to "loka_white_horse",
            "សេះស" to "loka_white_horse",
            "ມ້າຂາວ" to "loka_white_horse",
            "紳士馬" to "gentleman_white_horse",
            "領結馬" to "gentleman_white_horse",
            "點點襪馬" to "gentleman_white_horse",
            "绅士马" to "gentleman_white_horse",
            "领结马" to "gentleman_white_horse",
            "bowtie horse" to "gentleman_white_horse",
            "dapper horse" to "gentleman_white_horse",
            "しんしうま" to "gentleman_white_horse",
            "신사말" to "gentleman_white_horse",
            "ngựa nơ" to "gentleman_white_horse",
            "ม้าผูกโบว์" to "gentleman_white_horse",
            "kuda dasi" to "gentleman_white_horse",
            "kabayong pormal" to "gentleman_white_horse",
            "လည်စည်းမြင်း" to "gentleman_white_horse",
            "សេះចងបូ" to "gentleman_white_horse",
            "ມ້າຜູກໂບ" to "gentleman_white_horse",
        )
        for ((trig, expectedId) in multilingualSamples) {
            val hit = matcher.matchTail("test $trig", blocked = false)
            assertEquals("Failed multilingual pixel match for '$trig'", expectedId, hit?.id)
        }
        val lokaHorse = pack.items.firstOrNull { it.id == "loka_white_horse" }
        assertNotNull("Expected loka_white_horse item in safe-v1", lokaHorse)
        assertEquals(48, lokaHorse!!.cols)
        assertEquals(74, lokaHorse.rows)
        assertEquals(6, lokaHorse.frames.size)
        val gentlemanHorse = pack.items.firstOrNull { it.id == "gentleman_white_horse" }
        assertNotNull("Expected gentleman_white_horse item in safe-v1", gentlemanHorse)
        assertEquals(46, gentlemanHorse!!.cols)
        assertEquals(82, gentlemanHorse.rows)
        assertEquals(6, gentlemanHorse.frames.size)
        val ally = pack.items.firstOrNull { it.id == "helpful_ally" }
        assertNotNull("Expected helpful_ally item in safe-v1", ally)
        assertTrue("Expected 亞修連 trigger on helpful_ally", ally!!.triggers.contains("亞修連"))
        val forbiddenIds = setOf(
            "lich_helm", "frostmourne", "azure_eyes",
            "nvidia_logo", "amd_logo", "gemini_logo", "claude_logo", "chatgpt_logo", "tsmc_logo",
            "btc_logo", "eth_logo", "ada_logo", "zelda_triforce",
        )
        val directions = LinkedHashSet<String>()
        for (it in pack.items) {
            assertFalse("Forbidden warn/risk item leaked into app bundle: ${it.id}", it.id in forbiddenIds)
            assertFalse("Animation loop should default to false on ${it.id}", it.loop)
            val cam = it.camera
            assertNotNull("Expected cinematic camera pan on ${it.id}", cam)
            assertFalse("Camera should settle on full view (loop=false) on ${it.id}", cam!!.loop)
            assertEquals("Expected 3-keyframe close-up->pan->full-view on ${it.id}", 3, cam.keyframes.size)
            val k0 = cam.keyframes[0]
            val k1 = cam.keyframes[1]
            val k2 = cam.keyframes[2]
            assertEquals(0, k0.atMs)
            assertTrue("Close-up zoom must exceed 1.5x on ${it.id}", k0.zoom >= 1.8f && k1.zoom >= 1.8f)
            assertEquals("Final keyframe must zoom out to full view (1.0f) on ${it.id}", 1.0f, k2.zoom, 0.001f)
            assertEquals("Final keyframe must center cx=0.5 on ${it.id}", 0.5f, k2.cx, 0.001f)
            assertEquals("Final keyframe must center cy=0.5 on ${it.id}", 0.5f, k2.cy, 0.001f)
            assertTrue(
                "Final keyframe must finish before timed CRT close on ${it.id}",
                k2.atMs < it.durationMs - PixelKeycapRenderer.OPEN_TOTAL_MS - PixelKeycapRenderer.CLOSE_TOTAL_MS,
            )
            when {
                k0.cy < k1.cy -> directions.add("top_down")
                k0.cy > k1.cy -> directions.add("bottom_up")
                k0.cx < k1.cx -> directions.add("left_right")
                k0.cx > k1.cx -> directions.add("right_left")
            }
        }
        assertEquals(
            setOf("top_down", "bottom_up", "left_right", "right_left"),
            directions,
        )
    }

    @Test
    fun triggerMatcherMatchesLongestSuffixAndRespectsBlockedFlag() {
        val asset = File("src/main/assets/${PixelBoardLimits.BUILTIN_ASSET_PATH}")
        val pack = PixelPackParser.parse(asset.readText(Charsets.UTF_8)).pack!!
        val matcher = PixelTriggerMatcher(pack.items)

        assertEquals("taiwan_island", matcher.matchTail("我愛台灣", blocked = false)?.id)
        assertEquals("christmas_tree", matcher.matchTail("今年聖誕樹", blocked = false)?.id)
        assertEquals("loka_white_horse", matcher.matchTail("可愛小馬", blocked = false)?.id)
        assertEquals("loka_white_horse", matcher.matchTail("這是樂咖馬", blocked = false)?.id)
        assertEquals("loka_white_horse", matcher.matchTail("一隻小白馬", blocked = false)?.id)
        assertEquals("gentleman_white_horse", matcher.matchTail("可愛紳士馬", blocked = false)?.id)
        assertEquals("gentleman_white_horse", matcher.matchTail("戴領結馬", blocked = false)?.id)
        assertEquals("gentleman_white_horse", matcher.matchTail("點點襪馬", blocked = false)?.id)
        assertEquals("running_pony", matcher.matchTail("草原馬兒", blocked = false)?.id)
        assertEquals("running_pony", matcher.matchTail("ride a horse", blocked = false)?.id)
        assertEquals("scooter_tw", matcher.matchTail("騎機車", blocked = false)?.id)
        assertEquals("shiba_dog", matcher.matchTail("可愛柴犬", blocked = false)?.id)
        assertEquals("calico_cat", matcher.matchTail("招財三花貓", blocked = false)?.id)
        assertEquals("bubble_tea", matcher.matchTail("我想喝珍奶", blocked = false)?.id)
        assertEquals("happy_cny", matcher.matchTail("祝你新年快樂", blocked = false)?.id)

        assertNull(matcher.matchTail("台灣", blocked = true))
        assertNull(matcher.matchTail("柴犬", blocked = true))
        assertNull(matcher.matchTail("完全沒關係", blocked = false))
    }

    @Test
    fun secretUnlockCodeMatchesExactSequenceOnlyWhenAllowed() {
        val m = PixelSecretCodeMatcher()
        val seq = "*7533967#"
        for (i in 0 until seq.lastIndex) {
            assertFalse("Premature match at index $i", m.onNumericSymbolKey(seq[i].toString(), allowed = true))
        }
        assertTrue(m.onNumericSymbolKey("#", allowed = true))
        assertEquals(8, m.prefixDeleteCount)
        assertEquals("*7533967", m.secretPrefix)

        for (ch in seq) {
            assertFalse(m.onNumericSymbolKey(ch.toString(), allowed = false))
        }

        for (ch in "*753396") {
            assertFalse(m.onNumericSymbolKey(ch.toString(), allowed = true))
        }
        assertFalse(m.onNumericSymbolKey("8", allowed = true))
        m.onBackspace()
        assertFalse(m.onNumericSymbolKey("7", allowed = true))
        assertTrue(m.onNumericSymbolKey("#", allowed = true))
    }

    @Test
    fun parserStrictlyEnforcesSchemaParity() {
        val baseItem = """"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...",".#.","..."]]"""
        fun wrap(itemExtra: String = "", rootExtra: String = "", triggers: String = """["x"]"""): String {
            val item = baseItem.replace(""""triggers":["x"]""", """"triggers":$triggers""") + itemExtra
            return """{"schema":"kw-pixel-v1","pack_id":"ok-pack","version":"1.0.0","title":"OK"$rootExtra,"items":[{$item}]}"""
        }

        assertNull(PixelPackParser.parse(wrap()).error)
        assertNotNull(PixelPackParser.parse(wrap(rootExtra = ""","extra":1""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","extra":1""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","category":"unknown"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","category":" custom """")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""pack_id":"ok-pack"""", """"pack_id":" ok-pack"""")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""version":"1.0.0"""", """"version":"1.0.0 """")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""title":"OK"""", """"title":" OK"""")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""id":"x"""", """"id":"x """")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""name":"X"""", """"name":" X"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","fps":99""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","duration_ms":100""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","loop":"yes"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","pixel_style":"neon"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(triggers = """["dup","dup"]""")).error)
        assertNotNull(PixelPackParser.parse(wrap(triggers = """[" padded"]""")).error)
        assertNotNull(PixelPackParser.parse(wrap(triggers = """["padded "]""")).error)
        assertNotNull(
            PixelPackParser.parse(
                """{"schema":"kw-pixel-v1","pack_id":"bad-pack","version":"1.0.0","title":"Bad",
                   "items":[{"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...",".X.","..."]]}]}""",
            ).error,
        )
        assertNotNull(
            PixelPackParser.parse(
                """{"schema":"kw-pixel-v1","pack_id":"bad-pack","version":"1.0.0","title":"Bad",
                   "items":[{"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...","..","..."]]}]}""",
            ).error,
        )
    }

    @Test
    fun keycapFrameStateTracksCrtOpenSteadyCloseAndVariants() {
        val openDot = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 15L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(openDot)
        assertEquals(PixelKeycapRenderer.TransitionPhase.OPEN_DOT, openDot!!.phase)
        assertEquals(0f, openDot.contentAlpha, 0.001f)
        assertTrue(openDot.beamAlpha > 0.35f)

        val openLine = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 90L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(openLine)
        assertEquals(PixelKeycapRenderer.TransitionPhase.OPEN_LINE, openLine!!.phase)
        assertTrue(openLine.scaleX > 0.1f && openLine.scaleY < 0.1f)

        val openExpand = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 180L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(openExpand)
        assertEquals(PixelKeycapRenderer.TransitionPhase.OPEN_EXPAND, openExpand!!.phase)
        assertEquals(1f, openExpand.scaleX, 0.001f)
        assertTrue(openExpand.scaleY > 0.2f && openExpand.contentAlpha > 0.35f)

        val steady = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1230L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(steady)
        assertEquals(PixelKeycapRenderer.TransitionPhase.STEADY, steady!!.phase)
        assertEquals(1, steady.frameIndex) // (1230 - 230) = 1000ms -> 4 % 3 = 1
        assertEquals(1f, steady.contentAlpha, 0.001f)
        assertEquals(0f, steady.beamAlpha, 0.001f)

        val closeLine = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1820L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(closeLine)
        assertEquals(PixelKeycapRenderer.TransitionPhase.CLOSE_LINE, closeLine!!.phase)
        assertTrue(closeLine.scaleY < 1f && closeLine.beamAlpha > 0f)

        val closeShrink = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1910L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(closeShrink)
        assertEquals(PixelKeycapRenderer.TransitionPhase.CLOSE_DOT_SHRINK, closeShrink!!.phase)
        assertTrue(closeShrink.scaleX < 1f && closeShrink.beamAlpha > 0.9f)

        val closeFade = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1980L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(closeFade)
        assertEquals(PixelKeycapRenderer.TransitionPhase.CLOSE_DOT_FADE, closeFade!!.phase)
        assertTrue(closeFade.beamAlpha in 0f..1f)

        // Persistent mode stays in STEADY even after 5 minutes (0 allocations, never expires on timer)
        val persistentSteady = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 300_000L,
            durationMs = Long.MAX_VALUE,
            fps = 4,
            frameCount = 3,
            loop = true,
            persistent = true,
        )
        assertNotNull(persistentSteady)
        assertEquals(PixelKeycapRenderer.TransitionPhase.STEADY, persistentSteady!!.phase)
        assertEquals(1f, persistentSteady.contentAlpha, 0.001f)

        assertNull(
            PixelKeycapRenderer.computeFrameState(
                elapsedMs = 2000L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
            ),
        )

        // Verify optional en_variant parsing & fallback
        val withEnJson = """{"schema":"kw-pixel-v1","pack_id":"en-pack","version":"1.0.0","title":"EN",
            "items":[{"id":"pony","name":"小馬","triggers":["小馬"],"cols":3,"rows":3,"duration_ms":6000,
            "frames":[["...",".#.","..."]],
            "en_variant":{"cols":6,"rows":3,"frames":[["......","..##..","......"]]}}]}"""
        val parsed = PixelPackParser.parse(withEnJson)
        assertNull(parsed.error, parsed.error)
        val item = parsed.pack!!.items.first()
        assertEquals(3, item.resolveGrid(isEnglishSpace = false).cols)
        assertEquals(6, item.resolveGrid(isEnglishSpace = true).cols)

        val noEnJson = """{"schema":"kw-pixel-v1","pack_id":"zh-pack","version":"1.0.0","title":"ZH",
            "items":[{"id":"pony","name":"小馬","triggers":["小馬"],"cols":3,"rows":3,
            "frames":[["...",".#.","..."]]}]}"""
        val parsedZhOnly = PixelPackParser.parse(noEnJson).pack!!.items.first()
        assertEquals(3, parsedZhOnly.resolveGrid(isEnglishSpace = true).cols)
        assertFalse("Omitted loop must default to false", parsedZhOnly.loop)
        val explicitLoopJson = noEnJson.replace("\"cols\":3,", "\"cols\":3,\"loop\":true,")
        assertTrue("Explicit loop:true must remain supported", PixelPackParser.parse(explicitLoopJson).pack!!.items.first().loop)
    }

    @Test
    fun channelSwitchClosesPreviousItemThenOpensLatestAndRespectsSpaceCancel() {
        fun item(id: String): PixelItem = PixelItem(
            id = id,
            name = id,
            category = "custom",
            triggers = listOf(id),
            cols = 3,
            rows = 3,
            fps = 4,
            durationMs = 2000,
            loop = true,
            style = PixelRenderStyle.LCD_SQUARE,
            frames = listOf(PixelFrame(listOf("...", ".#.", "..."))),
        )

        val renderer = PixelKeycapRenderer(density = 1f)
        val a = item("taiwan")
        val b = item("pony")
        val c = item("duck")

        // 1. First persistent item starts immediately
        renderer.play(a, nowUptimeMs = 1000L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertEquals("taiwan", renderer.activeItemIdForTest())
        assertTrue(renderer.isPersistentActive())
        assertFalse(renderer.isChannelSwitchingForTest())

        // 2. Second item triggers quick CRT close (~190ms) while keeping A visible
        renderer.play(b, nowUptimeMs = 1500L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertEquals("taiwan", renderer.activeItemIdForTest())
        assertTrue(renderer.isChannelSwitchingForTest())
        assertTrue(renderer.isPersistentActive())
        assertEquals("playing", renderer.snapshotStats(1550L).stateCode)
        assertTrue(renderer.nextTickDelayMs(1550L) in 1L..PixelKeycapRenderer.CRT_TICK_MS)

        // 3. Rapid third item overwrites pending target without resetting close timer (no queue buildup)
        renderer.play(c, nowUptimeMs = 1580L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertEquals("taiwan", renderer.activeItemIdForTest())
        assertTrue(renderer.isChannelSwitchingForTest())

        // 4. Right before 190ms completes, still closing A
        assertTrue(renderer.isActive(1689L))
        assertEquals("taiwan", renderer.activeItemIdForTest())

        // 5. At 190ms, promotes straight to latest item C in persistent mode
        assertTrue(renderer.isActive(1690L))
        assertEquals("duck", renderer.activeItemIdForTest())
        assertFalse(renderer.isChannelSwitchingForTest())
        assertTrue(renderer.isPersistentActive())
        assertEquals(3L, renderer.snapshotStats(1700L).triggerCount)

        // 6. Channel switch followed by Space tap cancels pending persistent item and finishes closing cleanly
        renderer.play(a, nowUptimeMs = 2000L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertTrue(renderer.isChannelSwitchingForTest())
        assertTrue(renderer.requestGracefulClose(2050L))
        assertFalse(renderer.isChannelSwitchingForTest())
        assertFalse(renderer.isPersistentActive())
        assertFalse(renderer.isActive(2000L + PixelKeycapRenderer.CHANNEL_SWITCH_CLOSE_MS))
        assertNull(renderer.activeItemIdForTest())
    }

    @Test
    fun largeCanvasBoundsAndVirtualCameraZoomPanZoomOutWorkStrictly() {
        // 1. Wide 96x32 (3072 <= 4096) with zoom/pan/zoom-out camera passes
        val wideRow = ".".repeat(96)
        val wideRows = (0 until 32).joinToString(",") { "\"$wideRow\"" }
        val wideJson = """{"schema":"kw-pixel-v1","pack_id":"cam-wide","version":"1.0.0","title":"Wide Cam",
            "items":[{"id":"pano","name":"長卷","triggers":["長卷"],"cols":96,"rows":32,
            "frames":[[$wideRows]],
            "camera":{"loop":false,"keyframes":[
              {"at_ms":0,"cx":0.15,"cy":0.5,"zoom":3.0},
              {"at_ms":2000,"cx":0.85,"cy":0.5,"zoom":3.0},
              {"at_ms":3000,"cx":0.5,"cy":0.5,"zoom":1.0}
            ]}}]}"""
        val wideRes = PixelPackParser.parse(wideJson)
        assertNull(wideRes.error, wideRes.error)
        val cam = wideRes.pack!!.items.first().camera!!
        assertFalse(cam.loop)
        assertEquals(3, cam.keyframes.size)

        // 2. Tall 32x96 (3072 <= 4096) passes
        val tallRow = ".".repeat(32)
        val tallRows = (0 until 96).joinToString(",") { "\"$tallRow\"" }
        val tallJson = """{"schema":"kw-pixel-v1","pack_id":"cam-tall","version":"1.0.0","title":"Tall Cam",
            "items":[{"id":"tower","name":"高塔","triggers":["高塔"],"cols":32,"rows":96,
            "frames":[[$tallRows]]}]}"""
        assertNull(PixelPackParser.parse(tallJson).error)

        // 3. Square 64x64 (4096 == 4096) passes; 96x96 (9216 > 4096) fails
        val sqRow = ".".repeat(64)
        val sqRows = (0 until 64).joinToString(",") { "\"$sqRow\"" }
        val sqJson = """{"schema":"kw-pixel-v1","pack_id":"cam-sq","version":"1.0.0","title":"Sq",
            "items":[{"id":"sq","name":"方圖","triggers":["方圖"],"cols":64,"rows":64,
            "frames":[[$sqRows]]}]}"""
        assertNull(PixelPackParser.parse(sqJson).error)

        val hugeRow = ".".repeat(96)
        val hugeRows = (0 until 96).joinToString(",") { "\"$hugeRow\"" }
        val hugeJson = """{"schema":"kw-pixel-v1","pack_id":"cam-huge","version":"1.0.0","title":"Huge",
            "items":[{"id":"huge","name":"太大","triggers":["太大"],"cols":96,"rows":96,
            "frames":[[$hugeRows]]}]}"""
        assertNotNull(PixelPackParser.parse(hugeJson).error)

        // 4. Camera rejects non-monotonic at_ms, zoom > 8, < 2 keyframes, or unexpected key
        val badTimeJson = wideJson.replace("""{"at_ms":2000""", """{"at_ms":1000""").replace("""{"at_ms":3000""", """{"at_ms":500""")
        assertNotNull(PixelPackParser.parse(badTimeJson).error)
        assertNotNull(PixelPackParser.parse(wideJson.replace("\"zoom\":3.0", "\"zoom\":9.5")).error)
        assertNotNull(PixelPackParser.parse(wideJson.replace("\"cx\":0.15", "\"bad\":1,\"cx\":0.15")).error)

        // 5. Camera interpolation: start, midpoint ease, final hold, and loop wrap
        val p0 = PixelKeycapRenderer.evaluateCameraPose(cam, 0L)
        assertEquals(0.15f, p0.cx, 0.001f)
        assertEquals(3.0f, p0.zoom, 0.001f)

        val pMid = PixelKeycapRenderer.evaluateCameraPose(cam, 1000L)
        assertEquals(0.50f, pMid.cx, 0.001f)
        assertEquals(3.0f, pMid.zoom, 0.001f)

        val pEnd = PixelKeycapRenderer.evaluateCameraPose(cam, 5000L)
        assertEquals(0.50f, pEnd.cx, 0.001f)
        assertEquals(1.0f, pEnd.zoom, 0.001f)

        val loopCam = cam.copy(loop = true)
        val pLoop = PixelKeycapRenderer.evaluateCameraPose(loopCam, 3000L)
        assertEquals(0.15f, pLoop.cx, 0.001f)
        assertEquals(3.0f, pLoop.zoom, 0.001f)
    }

    @Test
    fun color256PaletteParsesValidatesAndBuildsZeroAllocLut() {
        // 1. Standard xterm-256 spot checks: ANSI 0..15, 6x6x6 cube 16..231, grayscale 232..255
        assertEquals(0xFF000000.toInt(), PixelColor256.argbForIndex(0))
        assertEquals(0xFFFF0000.toInt(), PixelColor256.argbForIndex(9))
        assertEquals(0xFFFFFFFF.toInt(), PixelColor256.argbForIndex(15))
        assertEquals(0xFF000000.toInt(), PixelColor256.argbForIndex(16))
        assertEquals(0xFFFF0000.toInt(), PixelColor256.argbForIndex(196)) // Pure vivid red
        assertEquals(0xFFFF87AF.toInt(), PixelColor256.argbForIndex(211)) // Soft pink
        assertEquals(0xFFFFFF00.toInt(), PixelColor256.argbForIndex(226)) // Bright yellow
        assertEquals(0xFFFFFFFF.toInt(), PixelColor256.argbForIndex(231)) // Pure white
        assertEquals(0xFF080808.toInt(), PixelColor256.argbForIndex(232)) // Darkest gray
        assertEquals(0xFFEEEEEE.toInt(), PixelColor256.argbForIndex(255)) // Lightest gray

        // 2. Valid 256-color heart item (mixing '.', '#', and palette keys 'R', 'P', 'W')
        val colorHeartJson = """{
            "schema":"kw-pixel-v1","pack_id":"color-heart-v1","version":"1.0.0","title":"彩色愛心",
            "items":[{
                "id":"red_heart","name":"紅愛心","category":"mood","triggers":["愛心","heart"],
                "cols":5,"rows":4,
                "palette":{"R":196,"P":211,"W":231},
                "frames":[[".R.R.","RWPRR",".RRR.","..#.."]],
                "en_variant":{"cols":7,"rows":4,"frames":[["..R.R..",".RWPRR.","..RRR..","...R..."]]}
            }]
        }"""
        val parsed = PixelPackParser.parse(colorHeartJson)
        assertNull(parsed.error, parsed.error)
        val item = parsed.pack!!.items[0]
        assertEquals(mapOf('R' to 196, 'P' to 211, 'W' to 231), item.palette)
        assertEquals(PixelColor256.LUT_OFF, item.colorLut['.'.code])
        assertEquals(PixelColor256.LUT_THEME_INK, item.colorLut['#'.code])
        assertEquals(0xFFFF0000.toInt(), item.colorLut['R'.code])
        assertEquals(0xFFFF87AF.toInt(), item.colorLut['P'.code])
        assertEquals(0xFFFFFFFF.toInt(), item.colorLut['W'.code])

        // 3. Reject out-of-range color code (>255 or <0), reserved symbol '.'/'#', empty palette, or undefined frame char
        assertNotNull(PixelPackParser.parse(colorHeartJson.replace("\"R\":196", "\"R\":256")).error)
        assertNotNull(PixelPackParser.parse(colorHeartJson.replace("\"R\":196", "\"R\":-1")).error)
        assertNotNull(PixelPackParser.parse(colorHeartJson.replace("\"R\":196", "\"#\":196")).error)
        assertNotNull(PixelPackParser.parse(colorHeartJson.replace("\"R\":196", "\".\":196")).error)
        assertNotNull(PixelPackParser.parse(colorHeartJson.replace("\"palette\":{\"R\":196,\"P\":211,\"W\":231},", "\"palette\":{},")).error)
        assertNotNull(PixelPackParser.parse(colorHeartJson.replace("RWPRR", "RXPRR")).error)
    }

    @Test
    fun parserStrictlyEnforcesPackBytesItemsFramesAndCellLimits() {
        val baseItem = """{"id":"a","name":"A","triggers":["a"],"cols":3,"rows":3,"frames":[["...",".#.","..."]]}"""
        val basePack = """{"schema":"kw-pixel-v1","pack_id":"lim","version":"1.0.0","title":"L","items":[$baseItem]}"""
        // Exact 1 MiB byte boundary (UTF-8 padding with leading whitespace)
        val padOk = " ".repeat(PixelBoardLimits.MAX_PACK_BYTES - basePack.toByteArray(Charsets.UTF_8).size)
        assertNull(PixelPackParser.parse(basePack + padOk).error)
        assertNotNull(PixelPackParser.parse(basePack + padOk + " ").error)

        // MAX_ITEMS = 200 pass, 201 fail
        val items200 = (1..PixelBoardLimits.MAX_ITEMS).joinToString(",") { i ->
            """{"id":"i$i","name":"I$i","triggers":["t$i"],"cols":3,"rows":3,"frames":[["...",".#.","..."]]}"""
        }
        assertNull(PixelPackParser.parse("""{"schema":"kw-pixel-v1","pack_id":"lim","version":"1.0.0","title":"L","items":[$items200]}""").error)
        val items201 = "$items200," + """{"id":"i201","name":"I201","triggers":["t201"],"cols":3,"rows":3,"frames":[["...",".#.","..."]]}"""
        assertNotNull(PixelPackParser.parse("""{"schema":"kw-pixel-v1","pack_id":"lim","version":"1.0.0","title":"L","items":[$items201]}""").error)

        // MAX_FRAMES = 16 pass, 17 fail
        val oneFrame = """["...",".#.","..."]"""
        val frames17 = (1..PixelBoardLimits.MAX_FRAMES + 1).joinToString(",") { oneFrame }
        assertNotNull(PixelPackParser.parse("""{"schema":"kw-pixel-v1","pack_id":"lim","version":"1.0.0","title":"L","items":[{"id":"f","name":"F","triggers":["f"],"cols":3,"rows":3,"frames":[$frames17]}]}""").error)

        // MAX_FRAME_CELLS = 4096 (65x64 = 4160 fails)
        val row65 = ".".repeat(65)
        val rows64 = (1..64).joinToString(",") { "\"$row65\"" }
        assertNotNull(PixelPackParser.parse("""{"schema":"kw-pixel-v1","pack_id":"lim","version":"1.0.0","title":"L","items":[{"id":"c","name":"C","triggers":["c"],"cols":65,"rows":64,"frames":[[$rows64]]}]}""").error)
    }

    @Test
    fun autoCloseDurationPlaysFullAnimationAndCameraThenHoldsOneSecondAndCloses() {
        val frames = List(6) { PixelFrame(listOf("...", ".#.", "...")) }
        val cam = PixelCameraSpec(
            loop = false,
            keyframes = listOf(
                PixelCameraKeyframe(atMs = 0, cx = 0.2f, cy = 0.5f, zoom = 2.0f),
                PixelCameraKeyframe(atMs = 2400, cx = 0.8f, cy = 0.5f, zoom = 2.0f),
                PixelCameraKeyframe(atMs = 3000, cx = 0.5f, cy = 0.5f, zoom = 1.0f),
            ),
        )
        val item = PixelItem(
            id = "anim_cam",
            name = "Anim",
            category = "custom",
            triggers = listOf("anim"),
            cols = 3,
            rows = 3,
            fps = 5, // 6 frames / 5 fps = 1200ms < 3000ms camera pan
            durationMs = 4500,
            loop = false,
            style = PixelRenderStyle.LCD_SQUARE,
            frames = frames,
            camera = cam,
        )
        val grid = item.resolveGrid(isEnglishSpace = false)
        val expectedMs = PixelKeycapRenderer.OPEN_TOTAL_MS + 3000L + 1000L + PixelKeycapRenderer.CLOSE_TOTAL_MS
        assertEquals(expectedMs, PixelKeycapRenderer.computeAutoCloseDurationMs(item, grid))

        val renderer = PixelKeycapRenderer(density = 1f)
        renderer.play(item, nowUptimeMs = 1000L, durationOverrideMs = 0)
        assertFalse(renderer.isPersistentActive())
        assertTrue(renderer.isActive(1000L + expectedMs - 10L))
        assertFalse(renderer.isActive(1000L + expectedMs))
    }

    @Test
    fun controllerDefaultTriggerRollIsIndependentTwentyFivePercent() {
        assertEquals(4, PixelBoardLimits.TRIGGER_PROBABILITY_DENOMINATOR)
        assertEquals(25, PixelBoardLimits.TRIGGER_PROBABILITY_PERCENT)

        // Exercise real PixelBoardController default triggerRoll directly (ThreadLocalRandom 1-in-4)
        val defaultCtrl = PixelBoardController(
            builtinJsonProvider = { null },
            customFileProvider = { null },
        )
        val sampleCount = 60_000
        var hits = 0
        var prevHit = false
        var consecutiveHits = 0
        repeat(sampleCount) {
            val h = defaultCtrl.rollDisplayChance()
            if (h) {
                hits++
                if (prevHit) consecutiveHits++
            }
            prevHit = h
        }
        val ratio = hits.toDouble() / sampleCount.toDouble()
        assertTrue("Expected independent ~25% (0.25), got $ratio", ratio in 0.235..0.265)
        assertTrue("Expected independent consecutive hits (~6.25%), got $consecutiveHits", consecutiveHits > 2_500)

        // Exercise injected triggerRoll gate via PixelBoardController.rollDisplayChance()
        val seq = listOf(true, true, false, false, true, false, false, true)
        var idx = 0
        val injectedCtrl = PixelBoardController(
            builtinJsonProvider = { null },
            customFileProvider = { null },
            triggerRoll = { seq[idx++] },
        )
        assertEquals(seq, List(seq.size) { injectedCtrl.rollDisplayChance() })
    }

    @Test
    fun controllerLeavingDevModeImmediatelyRevokesCustomPackSnapshotWithoutLeak() {
        val safeJson = """
            {
              "schema": "kw-pixel-v1",
              "pack_id": "safe-test",
              "version": "1.0.0",
              "title": "Safe",
              "items": [
                {
                  "id": "builtin_heart",
                  "name": "Heart",
                  "triggers": ["愛心"],
                  "cols": 3,
                  "rows": 3,
                  "fps": 4,
                  "duration_ms": 1800,
                  "frames": [[".#.", "###", ".#."]]
                }
              ]
            }
        """.trimIndent()
        val customJson = """
            {
              "schema": "kw-pixel-v1",
              "pack_id": "custom-test",
              "version": "1.0.0",
              "title": "Custom",
              "items": [
                {
                  "id": "dev_secret_item",
                  "name": "Secret",
                  "triggers": ["秘技"],
                  "cols": 3,
                  "rows": 3,
                  "fps": 4,
                  "duration_ms": 1800,
                  "frames": [["#.#", ".#.", "#.#"]]
                }
              ]
            }
        """.trimIndent()
        val tmpCustom = java.io.File.createTempFile("kw_custom_pixel_", ".json")
        try {
            tmpCustom.writeText(customJson, Charsets.UTF_8)
            val directExec = java.util.concurrent.Executor { it.run() }
            val ctrl = PixelBoardController(
                builtinJsonProvider = { safeJson },
                customFileProvider = { tmpCustom },
            )

            // 1. Developer mode loads both builtin and custom pack
            ctrl.preloadAsync(directExec, allowCustomPack = true)
            assertTrue(ctrl.loadedWithCustomAllowed())
            assertTrue(ctrl.getPackStats().hasCustomPack)
            assertEquals("dev_secret_item", ctrl.matchCommitted("秘技", enabled = true, blocked = false, allowCustomPack = true)?.id)

            // Even before preloadAsync runs, safe-only matchCommitted MUST refuse custom-loaded snapshot
            assertNull(ctrl.matchCommitted("秘技", enabled = true, blocked = false, allowCustomPack = false))

            // 2. Leaving dev mode queues async safe-only reload AND immediately revokes custom snapshot
            val pendingJobs = ArrayDeque<Runnable>()
            val deferredExec = java.util.concurrent.Executor { pendingJobs.addLast(it) }
            ctrl.preloadAsync(deferredExec, allowCustomPack = false)
            assertFalse("Stale custom snapshot must be cleared synchronously on dev-mode exit", ctrl.loadedWithCustomAllowed())
            assertNull(ctrl.matchCommitted("秘技", enabled = true, blocked = false, allowCustomPack = false))
            assertNull(ctrl.matchCommitted("秘技", enabled = true, blocked = false, allowCustomPack = true))

            // 3. After background safe-only reload completes, only builtin safe items match
            while (pendingJobs.isNotEmpty()) pendingJobs.removeFirst().run()
            assertFalse(ctrl.loadedWithCustomAllowed())
            assertFalse(ctrl.getPackStats().hasCustomPack)
            assertEquals("builtin_heart", ctrl.matchCommitted("愛心", enabled = true, blocked = false, allowCustomPack = false)?.id)
            assertNull(ctrl.matchCommitted("秘技", enabled = true, blocked = false, allowCustomPack = false))
        } finally {
            tmpCustom.delete()
        }
    }

    @Test
    fun autoCloseFreezesOnFinalFrameDuringOneSecondHoldEvenWhenLoopIsTrue() {
        val frames = List(6) { PixelFrame(listOf("...", ".#.", "...")) }
        val item = PixelItem(
            id = "looping_custom",
            name = "LoopingCustom",
            category = "custom",
            triggers = listOf("loop"),
            cols = 3,
            rows = 3,
            fps = 5, // 6 frames / 5 fps = 1200ms
            durationMs = 3000,
            loop = true,
            style = PixelRenderStyle.LCD_SQUARE,
            frames = frames,
            camera = null,
        )
        val grid = item.resolveGrid(isEnglishSpace = false)
        val holdFreezeAt = PixelKeycapRenderer.computeAutoCloseHoldFreezeMs(item, grid)
        val totalDuration = PixelKeycapRenderer.computeAutoCloseDurationMs(item, grid)
        assertEquals(1200L, holdFreezeAt)
        assertEquals(PixelKeycapRenderer.OPEN_TOTAL_MS + 1200L + 1000L + PixelKeycapRenderer.CLOSE_TOTAL_MS, totalDuration)

        // During the 1-second hold window (steadyElapsed = 1400ms & 1900ms), frame MUST stay frozen at last frame (5),
        // rather than wrapping back to frame 0/1 despite item.loop == true.
        val holdMid = PixelKeycapRenderer.computeFrameState(
            elapsedMs = PixelKeycapRenderer.OPEN_TOTAL_MS + 1400L,
            durationMs = totalDuration,
            fps = item.fps,
            frameCount = frames.size,
            loop = true,
            persistent = false,
            holdFreezeAtSteadyMs = holdFreezeAt,
        )
        assertNotNull(holdMid)
        assertEquals(PixelKeycapRenderer.TransitionPhase.STEADY, holdMid!!.phase)
        assertEquals(5, holdMid.frameIndex)

        val holdLate = PixelKeycapRenderer.computeFrameState(
            elapsedMs = PixelKeycapRenderer.OPEN_TOTAL_MS + 1900L,
            durationMs = totalDuration,
            fps = item.fps,
            frameCount = frames.size,
            loop = true,
            persistent = false,
            holdFreezeAtSteadyMs = holdFreezeAt,
        )
        assertNotNull(holdLate)
        assertEquals(5, holdLate!!.frameIndex)
    }

    @Test
    fun controllerRecoversAfterRejectedExecutionException() {
        val builtinJson = """{"schema":"kw-pixel-v1","pack_id":"safe-test","version":"1.0.0","title":"Safe",
            "items":[{"id":"ok_item","name":"OK","triggers":["測試"],"cols":3,"rows":3,"frames":[["...",".#.","..."]]}]}"""
        val ctrl = PixelBoardController(
            builtinJsonProvider = { builtinJson },
            customFileProvider = { null },
            triggerRoll = { true },
        )
        val rejectingExec = java.util.concurrent.Executor {
            throw java.util.concurrent.RejectedExecutionException("pool saturated")
        }
        ctrl.preloadAsync(rejectingExec, allowCustomPack = false)
        assertNull(ctrl.matchCommitted("測試", enabled = true, blocked = false, allowCustomPack = false))

        // Subsequent preload must not stay permanently stuck with loadInFlight=true.
        val directExec = java.util.concurrent.Executor { it.run() }
        ctrl.preloadAsync(directExec, allowCustomPack = false)
        assertEquals("ok_item", ctrl.matchCommitted("測試", enabled = true, blocked = false, allowCustomPack = false)?.id)
    }
}
