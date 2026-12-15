package dev.arcdesk.core.term

import dev.arcdesk.core.Resolution
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tan

/** A monospaced font's metrics in em units. The defaults are Android's monospace font (Droid Sans Mono). */
data class FontMetrics(
    val advance: Double = 1229.0 / 2048,
    val ascent: Double = 1901.0 / 2048,
    val descent: Double = 483.0 / 2048,
    /** Below the baseline. */
    val underlinePosition: Double = 0.1,
    /** Underlines, strikeouts and light box lines. Heavier than the font's own 0.05 em: thinner lines shimmer on the glasses. */
    val lineThickness: Double = 0.07,
    /** Above the baseline: about half the x-height. */
    val strikeoutPosition: Double = 0.27,
) {
    val lineHeight: Double get() = ascent + descent
}

/**
 * A terminal laid out on a texture (index SSH-03): the grid, the cell size in texture pixels, and the
 * font size that fills a cell. The texture is mapped onto the floating screen like a VNC framebuffer,
 * so text goes through the same curved mesh and sharpening.
 */
data class TermGrid(
    val cols: Int,
    val rows: Int,
    val cellW: Int,
    val cellH: Int,
    /** The em size to rasterize glyphs at, in texture pixels. */
    val fontPx: Double,
    /** From the top of a cell. */
    val baseline: Int,
    val underlineY: Int,
    val strikeY: Int,
    val lineThickness: Int,
    val textureW: Int,
    val textureH: Int,
    /** The top-left of the grid: space the cells do not fill is split evenly around them. */
    val originX: Int,
    val originY: Int,
    /** Texture pixels per degree of the screen's angular width. */
    val texPxPerDeg: Double,
    /** How many of the glasses' pixels a line is tall. */
    val glassesLinePx: Double,
) {
    /** A line's height in degrees. */
    val lineDeg: Double get() = cellH / texPxPerDeg
    /** Shorter lines than [TermSizing.MIN_READABLE_PX] glasses pixels are too small to read. */
    val readable: Boolean get() = glassesLinePx >= TermSizing.MIN_READABLE_PX
    fun cellX(col: Int) = originX + col * cellW
    fun cellY(row: Int) = originY + row * cellH
}

/**
 * Font sizing from a screen's angular size (index SSH-03, using the R§8.5 maths): the glasses show
 * about 48 pixels per degree, so a screen [width] metres wide at [distance] metres gets about that
 * many texture pixels per degree, times [SUPERSAMPLE]. Either the line height is fixed in degrees and
 * the grid is whatever fits, or the number of columns is fixed and the font is whatever fits.
 */
object TermSizing {
    /** About 22 glasses pixels per line: easy reading at 48 px/deg. */
    const val DEFAULT_LINE_DEG = 0.45
    /** Below this many glasses pixels (about 0.3 degrees) a line is too small to read. */
    const val MIN_READABLE_PX = 14.0
    /** Text is drawn at 1.5 times the glasses' resolution, so it stays sharp as the texture is resampled while the head moves. */
    const val SUPERSAMPLE = 1.5
    /** Every OpenGL ES 3 phone takes 4096-pixel textures. */
    const val MAX_TEXTURE = 4096

    /** The grid for lines [lineDeg] degrees tall on a screen [width] metres wide (width/height = [aspect]) at [distance]. */
    fun byLineHeight(
        width: Double, distance: Double, aspect: Double, lineDeg: Double = DEFAULT_LINE_DEG, font: FontMetrics = FontMetrics(),
        supersample: Double = SUPERSAMPLE, pxPerDeg: Double = Resolution.GLASSES_PX_PER_DEG, maxTexture: Int = MAX_TEXTURE,
    ): TermGrid {
        require(lineDeg > 0) { "line height must be positive" }
        val t = texture(width, distance, aspect, supersample, pxPerDeg, maxTexture)
        val cellH = max(1, (lineDeg * t.pxPerDeg).roundToInt())
        val fontPx = cellH / font.lineHeight
        val cellW = max(1, ceilish(fontPx * font.advance))
        return grid(t, cellW, cellH, fontPx, t.w / cellW, t.h / cellH, font, pxPerDeg)
    }

    /** The grid with [cols] columns across the same screen, and the largest font that fits them. */
    fun byColumns(
        width: Double, distance: Double, aspect: Double, cols: Int, font: FontMetrics = FontMetrics(),
        supersample: Double = SUPERSAMPLE, pxPerDeg: Double = Resolution.GLASSES_PX_PER_DEG, maxTexture: Int = MAX_TEXTURE,
    ): TermGrid {
        require(cols >= 1) { "at least one column" }
        val t = texture(width, distance, aspect, supersample, pxPerDeg, maxTexture)
        val c = min(cols, t.w)
        val cellW = max(1, t.w / c)
        val fontPx = cellW / font.advance
        val cellH = max(1, ceilish(fontPx * font.lineHeight))
        return grid(t, cellW, cellH, fontPx, c, t.h / cellH, font, pxPerDeg)
    }

    /**
     * The screen that shows exactly [cols] × [rows] with lines [lineDeg] degrees tall at [distance]
     * metres: its width in metres and its aspect (width / height), so that [byLineHeight] on it gives
     * that grid. Cells are whole pixels, so the grid is sized from the rounded cell, plus a pixel.
     * A grid wider or taller than [TermSizing.MAX_TEXTURE] pixels gets a smaller font there, so more
     * cells than asked for.
     */
    fun screenFor(
        cols: Int, rows: Int, distance: Double, lineDeg: Double = DEFAULT_LINE_DEG, font: FontMetrics = FontMetrics(),
        supersample: Double = SUPERSAMPLE, pxPerDeg: Double = Resolution.GLASSES_PX_PER_DEG,
    ): Pair<Double, Double> {
        require(cols >= 1 && rows >= 1 && distance > 0 && lineDeg > 0) { "bad grid" }
        val ppd = pxPerDeg * supersample
        val cellH = max(1, (lineDeg * ppd).roundToInt())
        val cellW = max(1, ceilish(cellH / font.lineHeight * font.advance))
        val w = cols * cellW + 1.0
        val h = rows * cellH + 1.0
        // the texture maps linearly onto the flat screen, so the aspect is the grid's in pixels
        return 2 * distance * tan(w / ppd / 2 * PI / 180) to w / h
    }

    private class Texture(val w: Int, val h: Int, val pxPerDeg: Double)

    private fun texture(width: Double, distance: Double, aspect: Double, supersample: Double, pxPerDeg: Double, maxTexture: Int): Texture {
        require(width > 0 && distance > 0 && aspect > 0) { "screen size, distance and aspect must be positive" }
        val angW = Resolution.angularWidthDeg(width, distance)
        var w = angW * pxPerDeg * supersample
        var h = w / aspect
        val scale = min(1.0, maxTexture / max(w, h))
        w *= scale; h *= scale
        val wi = max(1, w.roundToInt())
        return Texture(wi, max(1, h.roundToInt()), wi / angW)
    }

    private fun grid(t: Texture, cellW: Int, cellH: Int, fontPx: Double, cols: Int, rows: Int, font: FontMetrics, pxPerDeg: Double): TermGrid {
        val c = max(1, cols)
        val r = max(1, rows)
        val baseline = ((cellH - font.lineHeight * fontPx) / 2 + font.ascent * fontPx).roundToInt().coerceIn(0, cellH)
        val thick = max(1, (font.lineThickness * fontPx).roundToInt()).coerceAtMost(max(1, cellH / 4))
        val underlineY = (baseline + (font.underlinePosition * fontPx).roundToInt()).coerceIn(0, max(0, cellH - thick))
        val strikeY = (baseline - (font.strikeoutPosition * fontPx).roundToInt() - thick / 2).coerceIn(0, max(0, cellH - thick))
        return TermGrid(
            cols = c, rows = r, cellW = cellW, cellH = cellH, fontPx = fontPx, baseline = baseline,
            underlineY = underlineY, strikeY = strikeY, lineThickness = thick, textureW = t.w, textureH = t.h,
            originX = max(0, (t.w - c * cellW) / 2), originY = max(0, (t.h - r * cellH) / 2),
            texPxPerDeg = t.pxPerDeg, glassesLinePx = cellH * pxPerDeg / t.pxPerDeg,
        )
    }

    /** Rounds up, ignoring a hair over a whole number (so 16.02 px stays 16). */
    private fun ceilish(v: Double) = ceil(v - 0.05).toInt()
}

/** Solid rectangles in texture pixels, colours ARGB. Reused from frame to frame. */
class RectList {
    var size = 0; private set
    var x = IntArray(256); private set
    var y = IntArray(256); private set
    var w = IntArray(256); private set
    var h = IntArray(256); private set
    var argb = IntArray(256); private set

    fun clear() { size = 0 }

    fun add(x: Int, y: Int, w: Int, h: Int, argb: Int) {
        if (w <= 0 || h <= 0 || argb ushr 24 == 0) return
        if (size == this.x.size) grow()
        this.x[size] = x; this.y[size] = y; this.w[size] = w; this.h[size] = h; this.argb[size] = argb
        size++
    }

    /** Adds, or widens one of the last few rectangles that this one continues to the right. */
    fun addMerging(x: Int, y: Int, w: Int, h: Int, argb: Int) {
        if (w <= 0 || h <= 0 || argb ushr 24 == 0) return
        for (i in size - 1 downTo max(0, size - LOOKBACK)) {
            if (this.y[i] == y && this.h[i] == h && this.argb[i] == argb && this.x[i] + this.w[i] == x) { this.w[i] += w; return }
        }
        add(x, y, w, h, argb)
    }

    private fun grow() {
        val n = x.size * 2
        x = x.copyOf(n); y = y.copyOf(n); w = w.copyOf(n); h = h.copyOf(n); argb = argb.copyOf(n)
    }

    private companion object { const val LOOKBACK = 8 }
}

/** Glyphs to draw: a cell (or two, for a wide character) at a position, an atlas key and a colour. */
class GlyphList {
    var size = 0; private set
    var x = IntArray(1024); private set
    var y = IntArray(1024); private set
    var cells = IntArray(1024); private set
    var key = LongArray(1024); private set
    var argb = IntArray(1024); private set

    fun clear() { size = 0 }

    fun add(x: Int, y: Int, cells: Int, key: Long, argb: Int) {
        if (size == this.x.size) {
            val n = size * 2
            this.x = this.x.copyOf(n); this.y = this.y.copyOf(n); this.cells = this.cells.copyOf(n); this.key = this.key.copyOf(n); this.argb = this.argb.copyOf(n)
        }
        this.x[size] = x; this.y[size] = y; this.cells[size] = cells; this.key[size] = key; this.argb[size] = argb
        size++
    }
}

/**
 * A glyph's identity in the atlas: a code point (or a cluster of one with combining marks, by id) and
 * the style it is drawn in. Colour is not part of it: glyphs are rasterized as coverage and tinted.
 */
object GlyphKey {
    const val BOLD = 1L shl 32
    const val ITALIC = 1L shl 33
    const val WIDE = 1L shl 35
    private const val CLUSTER = 1L shl 34

    fun of(cp: Int, bold: Boolean, italic: Boolean, wide: Boolean): Long = cp.toLong() or style(bold, italic, wide)
    internal fun cluster(id: Int, bold: Boolean, italic: Boolean, wide: Boolean): Long = id.toLong() or CLUSTER or style(bold, italic, wide)
    private fun style(bold: Boolean, italic: Boolean, wide: Boolean) = (if (bold) BOLD else 0L) or (if (italic) ITALIC else 0L) or (if (wide) WIDE else 0L)

    fun isBold(k: Long) = k and BOLD != 0L
    fun isItalic(k: Long) = k and ITALIC != 0L
    fun isWide(k: Long) = k and WIDE != 0L
    fun isCluster(k: Long) = k and CLUSTER != 0L
    /** The code point, for a key that is not a cluster. */
    fun codePoint(k: Long): Int = (k and 0xFFFFFFFFL).toInt()
}

/** What to show of a terminal: how far back into the scrollback, and the blink and focus state. */
data class TermView(
    /** Lines scrolled back into the scrollback; 0 shows the live screen. Ignored on the alternate screen. */
    val scrollOffset: Int = 0,
    /** Blinking text and a blinking cursor show only while this is true; the app toggles it. */
    val blinkOn: Boolean = true,
    /** An unfocused screen shows a hollow cursor that does not blink. */
    val focused: Boolean = true,
    /** Only these rows of the view (to redraw rows that changed); all of them when null. */
    val rows: IntRange? = null,
)

/**
 * Turns a terminal's cells into what the GL renderer draws (execution plan 4.7), in texture pixels:
 * [backgrounds] first, then [glyphs] from the atlas and [shapes] in the text colour (underlines,
 * strikeouts, box drawing, block elements), then [overlay] (a bar, underline or hollow cursor).
 * The texture is cleared to [clearColor] first, which is see-through on the glasses by default.
 */
class TermLayout(var grid: TermGrid, var theme: TerminalTheme = TerminalTheme.SEE_THROUGH) {
    val backgrounds = RectList()
    val glyphs = GlyphList()
    val shapes = RectList()
    val overlay = RectList()
    var clearColor = 0; private set

    private val clusterIds = HashMap<String, Int>()
    private val clusters = ArrayList<String>()

    /** The text to rasterize for [key]. */
    fun text(key: Long): String =
        if (GlyphKey.isCluster(key)) clusters[GlyphKey.codePoint(key)] else TermLine.codePointToString(GlyphKey.codePoint(key))

    fun layout(term: Terminal, view: TermView = TermView()) {
        backgrounds.clear(); glyphs.clear(); shapes.clear(); overlay.clear()
        val g = grid
        val reverse = term.reverseVideo
        clearColor = theme.clearColor(reverse)
        val offset = if (term.altScreen) 0 else view.scrollOffset.coerceIn(0, term.scrollbackSize)
        val rowsShown = min(term.rows, g.rows)
        val colsShown = min(term.cols, g.cols)
        val rows = view.rows?.let { max(0, it.first)..min(rowsShown - 1, it.last) } ?: (0 until rowsShown)

        // the cursor, in view rows; on the right half of a wide character it covers the whole character
        val cursorRow = term.cursorY + offset
        var cursorCol = term.cursorX
        val cursorShown = term.cursorVisible && cursorRow in 0 until rowsShown && cursorCol < colsShown &&
            (view.blinkOn || !term.cursorBlink || !view.focused)
        val shape = when {
            !view.focused -> CURSOR_HOLLOW
            term.cursorStyle in 3..4 -> CURSOR_UNDERLINE
            term.cursorStyle in 5..6 -> CURSOR_BAR
            else -> CURSOR_BLOCK
        }
        var cursorCells = 1
        if (cursorShown) {
            val l = term.line(term.cursorY)
            if (cursorCol > 0 && cursorCol < l.cols && l.cp[cursorCol] == TermLine.WIDE_TAIL) cursorCol--
            if (cursorCol + 1 < min(l.cols, colsShown) && l.cp[cursorCol + 1] == TermLine.WIDE_TAIL) cursorCells = 2
        }

        for (vy in rows) {
            val idx = vy - offset
            val line = if (idx >= 0) term.line(idx) else term.scrollbackLine(term.scrollbackSize + idx)
            val blockAt = if (cursorShown && shape == CURSOR_BLOCK && vy == cursorRow) cursorCol else -1
            row(line, vy, min(line.cols, colsShown), reverse, view.blinkOn, blockAt)
        }

        if (cursorShown && shape != CURSOR_BLOCK && cursorRow in rows) {
            val x = g.cellX(cursorCol)
            val y = g.cellY(cursorRow)
            val w = cursorCells * g.cellW
            val c = 0xFF shl 24 or theme.cursor
            val t = g.lineThickness
            when (shape) {
                CURSOR_BAR -> overlay.add(x, y, max(t, g.cellW / 8), g.cellH, c)
                CURSOR_UNDERLINE -> max(t, g.cellH / 10).let { overlay.add(x, y + g.cellH - it, w, it, c) }
                else -> {
                    overlay.add(x, y, w, t, c); overlay.add(x, y + g.cellH - t, w, t, c)
                    overlay.add(x, y + t, t, g.cellH - 2 * t, c); overlay.add(x + w - t, y + t, t, g.cellH - 2 * t, c)
                }
            }
        }
    }

    private fun row(line: TermLine, vy: Int, cols: Int, reverse: Boolean, blinkOn: Boolean, blockAt: Int) {
        val g = grid
        val py = g.cellY(vy)
        var lastAttr = 0L
        var colors = theme.colors(0L, reverse)
        for (x in 0 until cols) {
            val c = line.cp[x]
            if (c == TermLine.WIDE_TAIL) continue
            val a = line.attr[x]
            if (a != lastAttr) { lastAttr = a; colors = theme.colors(a, reverse) }
            var fg = TerminalTheme.foregroundOf(colors)
            var bg = TerminalTheme.backgroundOf(colors)
            val cells = if (x + 1 < cols && line.cp[x + 1] == TermLine.WIDE_TAIL) 2 else 1
            val px = g.cellX(x)
            val w = cells * g.cellW
            if (x == blockAt) {
                // a block cursor: the cell in the cursor colour, its text in the cell's background colour
                fg = 0xFF shl 24 or (bg and 0xFFFFFF)
                bg = 0xFF shl 24 or theme.cursor
            }
            if (bg != clearColor) backgrounds.addMerging(px, py, w, g.cellH, bg)
            if (a and Attr.HIDDEN != 0L || (a and Attr.BLINK != 0L && !blinkOn)) continue
            val marks = line.marks(x)
            if (c > 0 && (c != ' '.code || marks != null)) {
                if (marks != null || !BoxDrawing.draw(c, px, py, g.cellW, g.cellH, g.lineThickness, fg, shapes)) {
                    glyphs.add(px, py, cells, key(c, marks, a, cells == 2), fg)
                }
            }
            decorations(a, px, py, w, fg)
        }
    }

    private fun key(c: Int, marks: String?, a: Long, wide: Boolean): Long {
        val bold = a and Attr.BOLD != 0L
        val italic = a and Attr.ITALIC != 0L
        if (marks == null) return GlyphKey.of(c, bold, italic, wide)
        val text = TermLine.codePointToString(c) + marks
        val id = clusterIds[text] ?: if (clusters.size >= MAX_CLUSTERS) return GlyphKey.of(c, bold, italic, wide)
        else clusters.size.also { clusters += text; clusterIds[text] = it }
        return GlyphKey.cluster(id, bold, italic, wide)
    }

    private fun decorations(a: Long, px: Int, py: Int, w: Int, fg: Int) {
        val g = grid
        val t = g.lineThickness
        val uy = py + g.underlineY
        when (Attr.underline(a)) {
            0 -> {}
            2 -> {
                val y1 = min(uy, py + g.cellH - 3 * t).coerceAtLeast(py)
                shapes.addMerging(px, y1, w, t, fg); shapes.addMerging(px, y1 + 2 * t, w, t, fg)
            }
            3 -> {  // curly: a square wave, four steps a cell
                val y1 = min(uy, py + g.cellH - 2 * t).coerceAtLeast(py)
                for (i in 0 until 4) {
                    val x0 = w * i / 4
                    shapes.add(px + x0, if (i % 2 == 0) y1 else y1 + t, w * (i + 1) / 4 - x0, t, fg)
                }
            }
            4 -> { var dx = 0; while (dx < w) { shapes.add(px + dx, uy, min(t, w - dx), t, fg); dx += 2 * t } }
            5 -> shapes.add(px + w / 6, uy, w - 2 * (w / 6), t, fg)
            else -> shapes.addMerging(px, uy, w, t, fg)
        }
        if (a and Attr.STRIKE != 0L) shapes.addMerging(px, py + g.strikeY, w, t, fg)
        if (a and Attr.OVERLINE != 0L) shapes.addMerging(px, py, w, t, fg)
    }

    private companion object {
        const val CURSOR_BLOCK = 0
        const val CURSOR_UNDERLINE = 1
        const val CURSOR_BAR = 2
        const val CURSOR_HOLLOW = 3
        const val MAX_CLUSTERS = 65_536
    }
}

/**
 * Box-drawing and block characters drawn as rectangles that fill the cell exactly, so lines join from
 * one cell to the next; a font's own glyphs leave gaps or overlaps at most sizes. tmux, htop, vim and
 * dialog draw their borders with these. Double lines, arcs and diagonals are left to the font.
 */
internal object BoxDrawing {
    /**
     * For U+2500 to U+257F: the weight (0 none, 1 light, 2 heavy) of the arm going left, right, up and
     * down from the centre; '.' where the character is drawn some other way. Generated from the
     * Unicode character names.
     */
    private const val ARMS =
        "1100220000110022................................0101020101020202" +
        "1001200110022002011002100120022010102010102020200111021101210112" +
        "0122022102120222101120111021101210222021201220221101210112012201" +
        "1102210212022202111021101210221011202120122022201111211112112211" +
        "112111121122212112212112121222212212212212222222................" +
        "................................................................" +
        "................................................................" +
        "................100000100100000120000020020000021200001221000021"

    /** Lower-left, lower-right, upper-left, ... quadrants (bits: 1 upper left, 2 upper right, 4 lower left, 8 lower right) for U+2596 to U+259F. */
    private val QUADRANTS = intArrayOf(4, 8, 1, 13, 9, 7, 11, 2, 6, 14)

    /** Draws [cp] into the cell at ([x], [y]) if it is one of these characters; false if the font should draw it. */
    fun draw(cp: Int, x: Int, y: Int, cw: Int, ch: Int, light: Int, fg: Int, out: RectList): Boolean {
        if (cp < 0x2500 || cp > 0x259F) return false
        if (cp >= 0x2580) return block(cp, x, y, cw, ch, fg, out)
        val heavy = min(max(light + 1, light * 2), max(1, min(cw, ch) / 3))
        fun th(weight: Int) = if (weight == 2) heavy else light
        when (cp) {
            0x2504, 0x2505, 0x2508, 0x2509, 0x254C, 0x254D -> {
                val t = th(if (cp and 1 == 1) 2 else 1)
                val n = when (cp) { 0x2504, 0x2505 -> 3; 0x2508, 0x2509 -> 4; else -> 2 }
                for (i in 0 until n) {
                    val x0 = cw * (6 * i + 1) / (6 * n)
                    val x1 = cw * (6 * i + 5) / (6 * n)
                    out.add(x + x0, y + (ch - t) / 2, max(1, x1 - x0), t, fg)
                }
                return true
            }
            0x2506, 0x2507, 0x250A, 0x250B, 0x254E, 0x254F -> {
                val t = th(if (cp and 1 == 1) 2 else 1)
                val n = when (cp) { 0x2506, 0x2507 -> 3; 0x250A, 0x250B -> 4; else -> 2 }
                for (i in 0 until n) {
                    val y0 = ch * (6 * i + 1) / (6 * n)
                    val y1 = ch * (6 * i + 5) / (6 * n)
                    out.add(x + (cw - t) / 2, y + y0, t, max(1, y1 - y0), fg)
                }
                return true
            }
        }
        val i = (cp - 0x2500) * 4
        if (ARMS[i] == '.') return false
        val l = ARMS[i] - '0'; val r = ARMS[i + 1] - '0'; val u = ARMS[i + 2] - '0'; val d = ARMS[i + 3] - '0'
        // where arms meet, each reaches across the widest stroke crossing it, so corners and joins close
        val vt = max(if (u > 0) th(u) else 0, if (d > 0) th(d) else 0)
        val ht = max(if (l > 0) th(l) else 0, if (r > 0) th(r) else 0)
        if (l > 0 && l == r) {
            out.addMerging(x, y + (ch - th(l)) / 2, cw, th(l), fg)
        } else {
            if (l > 0) { val t = th(l); val j = if (vt > 0) vt else t; out.addMerging(x, y + (ch - t) / 2, (cw - j) / 2 + j, t, fg) }
            if (r > 0) { val t = th(r); val j = if (vt > 0) vt else t; val x0 = (cw - j) / 2; out.addMerging(x + x0, y + (ch - t) / 2, cw - x0, t, fg) }
        }
        if (u > 0 && u == d) {
            out.add(x + (cw - th(u)) / 2, y, th(u), ch, fg)
        } else {
            if (u > 0) { val t = th(u); val j = if (ht > 0) ht else t; out.add(x + (cw - t) / 2, y, t, (ch - j) / 2 + j, fg) }
            if (d > 0) { val t = th(d); val j = if (ht > 0) ht else t; val y0 = (ch - j) / 2; out.add(x + (cw - t) / 2, y + y0, t, ch - y0, fg) }
        }
        return true
    }

    private fun block(cp: Int, x: Int, y: Int, cw: Int, ch: Int, fg: Int, out: RectList): Boolean {
        // in eighths of the cell
        fun eighths(x0: Int, y0: Int, x1: Int, y1: Int, color: Int = fg) {
            val a = (cw * x0 + 4) / 8; val b = (cw * x1 + 4) / 8
            val c = (ch * y0 + 4) / 8; val d = (ch * y1 + 4) / 8
            out.addMerging(x + a, y + c, b - a, d - c, color)
        }
        when (cp) {
            0x2580 -> eighths(0, 0, 8, 4)
            in 0x2581..0x2588 -> eighths(0, 8 - (cp - 0x2580), 8, 8)
            in 0x2589..0x258F -> eighths(0, 0, 8 - (cp - 0x2588), 8)
            0x2590 -> eighths(4, 0, 8, 8)
            in 0x2591..0x2593 -> eighths(0, 0, 8, 8, ((cp - 0x2590) * 64) shl 24 or (fg and 0xFFFFFF))
            0x2594 -> eighths(0, 0, 8, 1)
            0x2595 -> eighths(7, 0, 8, 8)
            else -> {
                val q = QUADRANTS[cp - 0x2596]
                if (q and 1 != 0) eighths(0, 0, 4, 4)
                if (q and 2 != 0) eighths(4, 0, 8, 4)
                if (q and 4 != 0) eighths(0, 4, 4, 8)
                if (q and 8 != 0) eighths(4, 4, 8, 8)
            }
        }
        return true
    }
}
