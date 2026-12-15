package dev.arcdesk.core.term

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TermSizingTest {
    private data class Case(val name: String, val width: Double, val distance: Double, val aspect: Double, val lineDeg: Double?, val cols: Int?,
                            val texture: Pair<Int, Int>, val cell: Pair<Int, Int>, val grid: Pair<Int, Int>)

    // expected values worked out separately (Python, same formulas): 48 px/deg × 1.5, Droid Sans Mono metrics
    private val cases = listOf(
        Case("default screen, default lines", 1.0, 1.6, 16.0 / 9, 0.45, null, 2499 to 1406, 17 to 32, 147 to 43),
        Case("default screen, small lines", 1.0, 1.6, 16.0 / 9, 0.3, null, 2499 to 1406, 12 to 22, 208 to 63),
        Case("default screen, large lines", 1.0, 1.6, 16.0 / 9, 0.8, null, 2499 to 1406, 30 to 58, 83 to 24),
        Case("small 4:3 screen far away", 0.5, 2.0, 4.0 / 3, 0.45, null, 1026 to 770, 17 to 32, 60 to 24),
        Case("huge screen: texture capped at 4096", 3.0, 1.0, 16.0 / 9, 0.45, null, 4096 to 2304, 9 to 16, 455 to 144),
        Case("80 columns", 1.0, 1.6, 16.0 / 9, null, 80, 2499 to 1406, 31 to 61, 80 to 23),
        Case("132 columns", 1.0, 1.6, 16.0 / 9, null, 132, 2499 to 1406, 18 to 35, 132 to 40),
        Case("200 columns on a small screen", 0.5, 2.0, 4.0 / 3, null, 200, 1026 to 770, 5 to 10, 200 to 77),
    )

    @Test fun gridsForSeveralScreens() {
        for (c in cases) {
            val g = if (c.cols != null) TermSizing.byColumns(c.width, c.distance, c.aspect, c.cols) else TermSizing.byLineHeight(c.width, c.distance, c.aspect, c.lineDeg!!)
            assertEquals(c.texture, g.textureW to g.textureH, c.name)
            assertEquals(c.cell, g.cellW to g.cellH, c.name)
            assertEquals(c.grid, g.cols to g.rows, c.name)
            // the grid fits, centred
            assertTrue(g.originX + g.cols * g.cellW <= g.textureW && g.originY + g.rows * g.cellH <= g.textureH, c.name)
            assertTrue(abs(g.originX - (g.textureW - g.originX - g.cols * g.cellW)) <= 1, c.name)
            // the font fills the line, and a glyph's advance fits its cell
            assertTrue(g.fontPx * FontMetrics().lineHeight <= g.cellH + 0.05 * 2 && g.fontPx * FontMetrics().advance <= g.cellW + 0.05, c.name)
            assertTrue(g.baseline in 1 until g.cellH && g.underlineY + g.lineThickness <= g.cellH && g.strikeY < g.baseline, c.name)
        }
    }

    @Test fun lineHeightIsKeptInDegreesAndGlassesPixels() {
        val g = TermSizing.byLineHeight(1.0, 1.6, 16.0 / 9)
        assertEquals(0.45, g.lineDeg, 0.01)
        assertEquals(21.3, g.glassesLinePx, 0.1)       // 0.45° at 48 px/deg, up to a whole texture pixel
        assertTrue(g.readable)
        // the capped texture has fewer pixels per degree, but a line is still as tall on the glasses
        val big = TermSizing.byLineHeight(3.0, 1.0, 16.0 / 9)
        assertEquals(0.45, big.lineDeg, 0.03)
        assertTrue(big.texPxPerDeg < g.texPxPerDeg)
    }

    @Test fun tooManyColumnsIsUnreadable() {
        assertFalse(TermSizing.byColumns(0.5, 2.0, 4.0 / 3, 200).readable)
        assertFalse(TermSizing.byLineHeight(1.0, 1.6, 16.0 / 9, lineDeg = 0.2).readable)
        assertTrue(TermSizing.byColumns(1.0, 1.6, 16.0 / 9, 132).readable)
    }

    @Test fun aScreenSizedForAGridShowsThatGrid() {
        for ((cols, rows) in listOf(80 to 24, 120 to 40, 200 to 60, 40 to 10)) for (distance in listOf(1.0, 1.6, 2.5)) for (lineDeg in listOf(0.35, 0.45, 0.6)) {
            val (width, aspect) = TermSizing.screenFor(cols, rows, distance, lineDeg)
            val g = TermSizing.byLineHeight(width, distance, aspect, lineDeg)
            val px = cols * (TermSizing.byLineHeight(1.0, 1.6, 16.0 / 9, lineDeg).cellW) + 1
            if (px <= TermSizing.MAX_TEXTURE) assertEquals(cols to rows, g.cols to g.rows, "$cols×$rows at $distance m, $lineDeg°")
            else assertTrue(g.cols >= cols && g.rows >= rows && g.textureW == TermSizing.MAX_TEXTURE, "$cols×$rows at $lineDeg°: capped, so at least that grid")
        }
    }
}

class TerminalThemeTest {
    private val see = TerminalTheme.SEE_THROUGH

    @Test fun the256ColourPalette() {
        assertEquals(0x000000, see.indexed(16)); assertEquals(0xFF0000, see.indexed(196)); assertEquals(0xFFFFFF, see.indexed(231))
        assertEquals(0x5F87AF, see.indexed(67)); assertEquals(0x080808, see.indexed(232)); assertEquals(0xEEEEEE, see.indexed(255))
        assertEquals(see.palette[9], see.indexed(9))
    }

    @Test fun defaultBackgroundIsSeeThroughAndBlackTextIsLifted() {
        val (fg, bg) = see.resolve(Attr.PLAIN)
        assertEquals(0, bg ushr 24, "the default background is not drawn")
        assertEquals(0xFFD0D0D0.toInt(), fg)
        assertEquals(see.clearColor(), bg)
        val (black, _) = see.resolve(Attr.withFg(Attr.PLAIN, Attr.indexed(0)))
        assertTrue(TerminalTheme.luma(black and 0xFFFFFF) >= 0.3 - 0.005, "black text on nothing would be invisible on the glasses")
        val (blackOnWhite, white) = see.resolve(Attr.withBg(Attr.withFg(Attr.PLAIN, Attr.indexed(0)), Attr.indexed(15)))
        assertEquals(0xFF000000.toInt(), blackOnWhite, "on an explicit background black stays black")
        assertEquals(0xFFFFFFFF.toInt(), white)
    }

    @Test fun inverseDimHiddenAndReverseVideo() {
        val (fg, bg) = see.resolve(Attr.INVERSE)
        assertEquals(0xFF000000.toInt(), fg); assertEquals(0xFFD0D0D0.toInt(), bg)
        val (dim, _) = TerminalTheme.OPAQUE.resolve(Attr.DIM)
        assertEquals(0xFF7D7D7D.toInt(), dim, "60% of D0 over black")
        val (hidden, hbg) = TerminalTheme.OPAQUE.resolve(Attr.HIDDEN)
        assertEquals(hbg, hidden)
        val (rfg, rbg) = see.resolve(Attr.PLAIN, reverseVideo = true)
        assertEquals(0xFF000000.toInt(), rfg); assertEquals(0xFFD0D0D0.toInt(), rbg)
        assertEquals(0xFFD0D0D0.toInt(), see.clearColor(reverseVideo = true))
    }

    @Test fun truecolourAndBoldAsBright() {
        val opaque = TerminalTheme.OPAQUE
        assertEquals(0xFF123456.toInt(), opaque.resolve(Attr.withFg(Attr.PLAIN, Attr.rgb(0x12, 0x34, 0x56))).first)
        val bright = opaque.copy(boldIsBright = true)
        assertEquals(0xFF000000.toInt() or opaque.palette[9], bright.resolve(Attr.withFg(Attr.BOLD, Attr.indexed(1))).first)
        assertEquals(0xFF000000.toInt() or opaque.palette[1], opaque.resolve(Attr.withFg(Attr.BOLD, Attr.indexed(1))).first)
    }

    @Test fun darkGreyPanelIsMostlyOpaque() {
        val bg = TerminalTheme.DARK_GREY.resolve(Attr.PLAIN).second
        assertEquals(0xD9, bg ushr 24)
        assertEquals(0x1E1E1E, bg and 0xFFFFFF)
    }
}

class TermLayoutTest {
    private val grid = TermGrid(cols = 10, rows = 4, cellW = 10, cellH = 20, fontPx = 17.0, baseline = 16, underlineY = 17, strikeY = 10,
        lineThickness = 2, textureW = 110, textureH = 86, originX = 5, originY = 3, texPxPerDeg = 72.0, glassesLinePx = 13.3)

    private fun lay(input: String, theme: TerminalTheme = TerminalTheme.OPAQUE, view: TermView = TermView(), setup: (Terminal) -> Unit = {}): Pair<Terminal, TermLayout> {
        val t = Terminal(10, 4).also(setup)
        t.feed(input)
        return t to TermLayout(grid, theme).also { it.layout(t, view) }
    }

    private fun TermLayout.glyphText() = (0 until glyphs.size).map { text(glyphs.key[it]) }
    private fun RectList.all() = (0 until size).map { listOf(x[it], y[it], w[it], h[it]) }

    @Test fun glyphsSitInTheirCells() {
        val (_, l) = lay("hi\r\n\u001b[3Cx")
        assertEquals(listOf("h", "i", "x"), l.glyphText())
        assertEquals(listOf(5, 15, 35), (0 until 3).map { l.glyphs.x[it] })
        assertEquals(listOf(3, 3, 23), (0 until 3).map { l.glyphs.y[it] })
        assertEquals(0xFFD0D0D0.toInt(), l.glyphs.argb[0])
    }

    @Test fun backgroundRunsMergeAndDefaultIsNotDrawn() {
        val (_, l) = lay("\u001b[41mabc\u001b[42md\u001b[0m e\u001b[H", view = TermView(focused = false))
        assertEquals(listOf(listOf(5, 3, 30, 20), listOf(35, 3, 10, 20)), l.backgrounds.all())
        assertEquals(0xFF000000.toInt() or TerminalTheme.OPAQUE.palette[1], l.backgrounds.argb[0])
    }

    @Test fun styleIsPartOfTheGlyphKey() {
        val (_, l) = lay("\u001b[1ma\u001b[3ma\u001b[0ma")
        val k = (0 until 3).map { l.glyphs.key[it] }
        assertEquals(3, k.toSet().size)
        assertTrue(GlyphKey.isBold(k[0]) && !GlyphKey.isItalic(k[0]))
        assertTrue(GlyphKey.isBold(k[1]) && GlyphKey.isItalic(k[1]))
        assertEquals('a'.code, GlyphKey.codePoint(k[2]))
    }

    @Test fun wideCharactersAndClusters() {
        val (_, l) = lay("日é")
        assertEquals(listOf("日", "é"), l.glyphText())
        assertEquals(2, l.glyphs.cells[0]); assertTrue(GlyphKey.isWide(l.glyphs.key[0]))
        assertEquals(25, l.glyphs.x[1])
        assertTrue(GlyphKey.isCluster(l.glyphs.key[1]))
    }

    @Test fun hiddenAndBlinkingText() {
        assertEquals(listOf("b"), lay("\u001b[8ma\u001b[0mb").second.glyphText())
        assertEquals(listOf("a", "b"), lay("\u001b[5ma\u001b[0mb").second.glyphText())
        assertEquals(listOf("b"), lay("\u001b[5ma\u001b[0mb", view = TermView(blinkOn = false)).second.glyphText())
    }

    @Test fun underlineStylesStrikeAndOverline() {
        fun shapes(sgr: String) = lay("\u001b[${sgr}mab\u001b[0m\u001b[H", view = TermView(focused = false)).second.shapes.all()
        assertEquals(listOf(listOf(5, 20, 20, 2)), shapes("4"), "one underline across both cells")
        assertEquals(listOf(listOf(5, 17, 20, 2), listOf(5, 21, 20, 2)), shapes("4:2"))
        assertEquals(8, shapes("4:3").size, "curly: four steps a cell")
        assertEquals(listOf(listOf(5, 13, 20, 2)), shapes("9"))
        assertEquals(listOf(listOf(5, 3, 20, 2)), shapes("53"))
        assertEquals(6, shapes("4:4").size, "dotted: 2 on, 2 off")
        assertEquals(2, shapes("4:5").size, "dashed: one dash a cell")
    }

    @Test fun blockCursorInvertsItsCell() {
        val (_, l) = lay("ab\u001b[1;2H")
        val c = l.backgrounds.size - 1
        assertEquals(listOf(15, 3, 10, 20), l.backgrounds.all()[c])
        assertEquals(0xFFFFFFFF.toInt(), l.backgrounds.argb[c])
        assertEquals(0xFF000000.toInt(), l.glyphs.argb[1], "the letter under the cursor in the background colour")
        assertEquals(0xFFD0D0D0.toInt(), l.glyphs.argb[0])
        assertEquals(0, l.overlay.size)
    }

    @Test fun cursorShapesFocusAndBlink() {
        assertEquals(listOf(listOf(5, 3, 2, 20)), lay("\u001b[6 q").second.overlay.all(), "bar")
        assertEquals(listOf(listOf(5, 21, 10, 2)), lay("\u001b[4 q").second.overlay.all(), "underline")
        assertEquals(4, lay("", view = TermView(focused = false)).second.overlay.size, "hollow when unfocused")
        assertEquals(0, lay("\u001b[?25l").second.overlay.size + lay("\u001b[?25l").second.backgrounds.size, "hidden")
        assertEquals(0, lay("\u001b[1 q", view = TermView(blinkOn = false)).second.backgrounds.size, "blinking, in its off phase")
        assertEquals(1, lay("\u001b[2 q", view = TermView(blinkOn = false)).second.backgrounds.size, "steady")
        assertEquals(4, lay("\u001b[1 q", view = TermView(blinkOn = false, focused = false)).second.overlay.size, "unfocused never blinks")
        val wide = lay("日\u001b[1;2H\u001b[6 q\u001b[4 q").second.overlay.all()
        assertEquals(listOf(listOf(5, 21, 20, 2)), wide, "on the right half of a wide character the cursor covers both halves")
    }

    @Test fun scrollbackView() {
        val (t, l) = lay("1\r\n2\r\n3\r\n4\r\n5\r\n6")
        assertEquals(2, t.scrollbackSize)
        l.layout(t, TermView(scrollOffset = 2))
        assertEquals(listOf("1", "2", "3", "4"), l.glyphText())
        assertEquals(0, l.overlay.size + l.backgrounds.size, "the cursor's row is scrolled out of view")
        l.layout(t, TermView(scrollOffset = 99))
        assertEquals(listOf("1", "2", "3", "4"), l.glyphText(), "clamped to the scrollback")
        t.feed("\u001b[?1049h")
        l.layout(t, TermView(scrollOffset = 2))
        assertEquals(emptyList(), l.glyphText(), "no scrollback on the alternate screen")
    }

    @Test fun onlyTheRowsAskedFor() {
        val (t, l) = lay("a\r\nb\r\nc\r\nd")
        l.layout(t, TermView(rows = 1..2))
        assertEquals(listOf("b", "c"), l.glyphText())
    }

    @Test fun seeThroughThemeDrawsNoBackgroundAndReverseVideoDoes() {
        val (t, l) = lay("ab", theme = TerminalTheme.SEE_THROUGH, view = TermView(focused = false))
        assertEquals(0, l.backgrounds.size)
        assertEquals(0, l.clearColor ushr 24)
        t.feed("\u001b[?5h")
        l.layout(t, TermView(focused = false))
        assertEquals(0xFFD0D0D0.toInt(), l.clearColor)
        assertEquals(0, l.backgrounds.size, "every cell is the (now opaque) clear colour")
        assertEquals(0xFF000000.toInt(), l.glyphs.argb[0])
    }

    @Test fun aGridSmallerThanTheTerminalIsCropped() {
        val t = Terminal(20, 6)
        t.feed("0123456789ABCDEFGHIJ\r\n\r\n\r\n\r\n\r\nlast")
        val l = TermLayout(grid).also { it.layout(t) }
        assertEquals("0123456789".map { it.toString() }, l.glyphText())
        assertTrue((0 until l.glyphs.size).all { l.glyphs.x[it] + 10 <= 110 })
    }
}

class BoxDrawingTest {
    private val grid = TermGrid(cols = 10, rows = 4, cellW = 10, cellH = 20, fontPx = 17.0, baseline = 16, underlineY = 17, strikeY = 10,
        lineThickness = 2, textureW = 100, textureH = 80, originX = 0, originY = 0, texPxPerDeg = 72.0, glassesLinePx = 13.3)

    private fun shapes(text: String): List<List<Int>> {
        val t = Terminal(10, 4)
        t.feed(text + "\u001b[4;10H")
        val l = TermLayout(grid, TerminalTheme.OPAQUE).also { it.layout(t, TermView(focused = false)) }
        assertEquals(0, l.glyphs.size, "drawn as shapes, not glyphs")
        return (0 until l.shapes.size).map { listOf(l.shapes.x[it], l.shapes.y[it], l.shapes.w[it], l.shapes.h[it]) }
    }

    @Test fun linesJoinAcrossCells() {
        assertEquals(listOf(listOf(0, 9, 40, 2)), shapes("────"), "one rectangle for a run")
        assertEquals(listOf(listOf(4, 0, 2, 20)), shapes("│"))
        // ┌──┐ : the top edge is one rectangle; the corners' down arms start at the top of the line
        assertEquals(listOf(listOf(4, 9, 32, 2), listOf(4, 9, 2, 11), listOf(34, 9, 2, 11)), shapes("┌──┐"))
    }

    @Test fun heavyAndMixedWeights() {
        assertEquals(listOf(listOf(0, 8, 10, 3)), shapes("━"), "heavy is at most a third of the cell")
        // ┽: heavy left, light right, light vertical
        assertEquals(listOf(listOf(0, 8, 6, 3), listOf(4, 9, 6, 2), listOf(4, 0, 2, 20)), shapes("┽"))
    }

    @Test fun cornersAndJunctionsCloseUp() {
        // every arm of ┼ reaches the centre, and the drawn pixels are connected
        for (ch in "┼├┤┬┴┌┐└┘╋┏┓┗┛") {
            val rects = shapes(ch.toString())
            val px = HashSet<Pair<Int, Int>>()
            for ((x, y, w, h) in rects) for (i in x until x + w) for (j in y until y + h) px += i to j
            assertTrue(4 to 9 in px || 5 to 10 in px, "$ch covers the centre")
            val seen = HashSet<Pair<Int, Int>>(); val todo = ArrayDeque(listOf(px.first()))
            while (todo.isNotEmpty()) { val p = todo.removeLast(); if (p !in px || !seen.add(p)) continue
                todo += (p.first + 1 to p.second); todo += (p.first - 1 to p.second); todo += (p.first to p.second + 1); todo += (p.first to p.second - 1) }
            assertEquals(px.size, seen.size, "$ch is one connected shape")
        }
    }

    @Test fun dashesAndBlocks() {
        assertEquals(3, shapes("┄").size)
        assertEquals(4, shapes("┊").size)
        assertEquals(listOf(listOf(0, 0, 30, 20)), shapes("███"))
        assertEquals(listOf(listOf(0, 0, 10, 10)), shapes("▀"))
        assertEquals(listOf(listOf(0, 10, 10, 10)), shapes("▄"))
        assertEquals(listOf(listOf(0, 0, 5, 20)), shapes("▌"))
        assertEquals(listOf(listOf(0, 18, 10, 2)), shapes("▁"))
        assertEquals(listOf(listOf(0, 0, 5, 10), listOf(0, 10, 10, 10)), shapes("▙"), "the lower quadrants join")
    }

    @Test fun shadesAreTranslucent() {
        val t = Terminal(10, 4)
        t.feed("░▒▓\u001b[4;10H")
        val l = TermLayout(grid, TerminalTheme.OPAQUE).also { it.layout(t, TermView(focused = false)) }
        assertEquals(listOf(0x40, 0x80, 0xC0), (0 until 3).map { l.shapes.argb[it] ushr 24 })
    }

    @Test fun doubleLinesAndArcsAreLeftToTheFont() {
        val t = Terminal(10, 4)
        t.feed("═╭╱\u001b[4;10H")
        val l = TermLayout(grid).also { it.layout(t, TermView(focused = false)) }
        assertEquals(3, l.glyphs.size)
        assertEquals(0, l.shapes.size)
    }
}

class GlyphAtlasTest {
    @Test fun placesReusesAndKeepsSlotsApart() {
        val a = GlyphAtlas(width = 64, height = 64, cellW = 6, cellH = 12, margin = 1)
        a.beginFrame()
        val keys = (0 until 20).map { GlyphKey.of('a'.code + it, bold = false, italic = false, wide = false) } + GlyphKey.of(0x65E5, false, false, wide = true)
        val slots = keys.map { k -> a.lookup(k).takeIf { it >= 0 } ?: a.allocate(k) }
        assertTrue(slots.all { it >= 0 })
        assertEquals(slots, keys.map { a.lookup(it) }, "found again")
        val boxes = slots.map { s -> listOf(a.slotX(s), a.slotY(s), a.slotWidth(a.isWide(s)), a.slotH) }
        for (i in boxes.indices) {
            val (x, y, w, h) = boxes[i]
            assertTrue(x >= 0 && y >= 0 && x + w <= 64 && y + h <= 64, "slot $i inside the texture")
            for (j in 0 until i) { val (x2, y2, w2, h2) = boxes[j]; assertTrue(x + w <= x2 || x2 + w2 <= x || y + h <= y2 || y2 + h2 <= y, "slots $i and $j overlap") }
        }
        assertEquals(14, boxes.last()[2], "a wide slot is two cells plus margins")
    }

    @Test fun evictsTheLeastRecentlyDrawnButNeverOneDrawnThisFrame() {
        // 2 shelves of 4 narrow slots
        val a = GlyphAtlas(width = 32, height = 28, cellW = 6, cellH = 12, margin = 1)
        val k = (0 until 12).map { GlyphKey.of(0x41 + it, false, false, false) }
        a.beginFrame()
        for (i in 0 until 8) assertTrue(a.allocate(k[i]) >= 0)
        assertEquals(-1, a.allocate(k[8]), "full, and every glyph is in this frame")
        a.beginFrame()
        for (i in 1 until 8) a.lookup(k[i])          // k[0] not drawn this frame
        val s = a.allocate(k[8])
        assertTrue(s >= 0)
        assertEquals(-1, a.lookup(k[0]), "k[0] gave up its slot")
        assertEquals(1, a.evictions)
        a.beginFrame()
        for (i in 2 until 9) a.lookup(k[i])          // k[1] is now the oldest
        a.allocate(k[9])
        assertEquals(-1, a.lookup(k[1]))
        assertEquals(8, a.glyphCount)
    }

    @Test fun clearForgetsEverything() {
        val a = GlyphAtlas(64, 64, 6, 12)
        a.beginFrame(); a.allocate(GlyphKey.of(0x41, false, false, false))
        a.clear()
        assertEquals(-1, a.lookup(GlyphKey.of(0x41, false, false, false)))
        assertEquals(0, a.slots)
    }

    @Test fun sizedForAGrid() {
        for (g in listOf(TermSizing.byLineHeight(1.0, 1.6, 16.0 / 9), TermSizing.byLineHeight(3.0, 1.0, 16.0 / 9), TermSizing.byColumns(1.0, 1.6, 16.0 / 9, 80))) {
            val a = GlyphAtlas.forGrid(g)
            assertTrue(a.width <= 4096 && a.height <= 4096)
            assertTrue(a.width and (a.width - 1) == 0 && a.height and (a.height - 1) == 0, "powers of two")
            a.beginFrame()
            var placed = 0
            for (cp in 0x21 until 0x21 + 1024) if (a.allocate(GlyphKey.of(cp, cp % 2 == 0, cp % 3 == 0, false)) >= 0) placed++
            for (cp in 0x4E00 until 0x4E00 + 128) if (a.allocate(GlyphKey.of(cp, false, false, true)) >= 0) placed++
            assertEquals(1024 + 128, placed, "cells ${g.cellW}×${g.cellH}: atlas ${a.width}×${a.height}")
        }
    }
}
