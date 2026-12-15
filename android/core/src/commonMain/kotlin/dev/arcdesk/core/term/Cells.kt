package dev.arcdesk.core.term

/** How many cells a character takes, as glibc's wcwidth says (see [CharWidthTable]). */
object CharWidth {
    fun of(cp: Int): Int = when {
        cp < 0x20 || cp in 0x7F..0x9F -> 0
        cp < 0x300 -> 1                                   // Latin-1 and Latin Extended, the common case
        inRanges(CharWidthTable.ZERO, cp) -> 0
        inRanges(CharWidthTable.WIDE, cp) -> 2
        else -> 1
    }

    private fun inRanges(r: IntArray, cp: Int): Boolean {
        var lo = 0
        var hi = r.size / 2 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                cp < r[2 * mid] -> hi = mid - 1
                cp > r[2 * mid + 1] -> lo = mid + 1
                else -> return true
            }
        }
        return false
    }
}

/**
 * A cell's look packed in a Long: foreground colour (bits 0–25), background colour (26–51) and
 * flags (52–62). A colour is [Attr.DEFAULT_COLOR], a palette index or 24-bit RGB.
 */
object Attr {
    const val PLAIN = 0L
    const val DEFAULT_COLOR = 0
    private const val INDEXED = 1 shl 24
    private const val RGB = 2 shl 24
    private const val COLOR_MASK = 0x3FFFFFFL

    fun indexed(i: Int): Int = INDEXED or (i and 0xFF)
    fun rgb(r: Int, g: Int, b: Int): Int = RGB or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    fun isIndexed(c: Int) = c and (3 shl 24) == INDEXED
    fun isRgb(c: Int) = c and (3 shl 24) == RGB
    fun index(c: Int) = c and 0xFF
    fun rgbValue(c: Int) = c and 0xFFFFFF

    fun fg(a: Long): Int = (a and COLOR_MASK).toInt()
    fun bg(a: Long): Int = ((a ushr 26) and COLOR_MASK).toInt()
    fun withFg(a: Long, c: Int): Long = (a and COLOR_MASK.inv()) or c.toLong()
    fun withBg(a: Long, c: Int): Long = (a and (COLOR_MASK shl 26).inv()) or (c.toLong() shl 26)

    const val BOLD = 1L shl 52
    const val DIM = 1L shl 53
    const val ITALIC = 1L shl 54
    private const val UNDERLINE_SHIFT = 55
    private const val UNDERLINE_MASK = 7L shl UNDERLINE_SHIFT
    const val BLINK = 1L shl 58
    const val INVERSE = 1L shl 59
    const val HIDDEN = 1L shl 60
    const val STRIKE = 1L shl 61
    const val OVERLINE = 1L shl 62

    /** 0 none, 1 single, 2 double, 3 curly, 4 dotted, 5 dashed. */
    fun underline(a: Long): Int = ((a and UNDERLINE_MASK) ushr UNDERLINE_SHIFT).toInt()
    fun withUnderline(a: Long, style: Int): Long = (a and UNDERLINE_MASK.inv()) or ((style.toLong() and 7) shl UNDERLINE_SHIFT)

    /** What erasing leaves behind: the background colour only (xterm's background colour erase). */
    fun erase(pen: Long): Long = withBg(PLAIN, bg(pen))

    fun describe(a: Long): String = buildList {
        fun color(c: Int) = when { isIndexed(c) -> "${index(c)}"; isRgb(c) -> "#" + rgbValue(c).toString(16).padStart(6, '0'); else -> "default" }
        if (fg(a) != DEFAULT_COLOR) add("fg=${color(fg(a))}")
        if (bg(a) != DEFAULT_COLOR) add("bg=${color(bg(a))}")
        for ((bit, name) in listOf(BOLD to "bold", DIM to "dim", ITALIC to "italic", BLINK to "blink", INVERSE to "inverse", HIDDEN to "hidden", STRIKE to "strike", OVERLINE to "overline"))
            if (a and bit != 0L) add(name)
        if (underline(a) != 0) add("underline=${underline(a)}")
    }.joinToString(" ").ifEmpty { "plain" }
}

/**
 * One row of cells. [cp] holds a code point per cell: 0 for a cell never written, and [WIDE_TAIL] for
 * the right half of a two-cell character. Combining marks after a cell's character are kept apart,
 * since few cells have them.
 */
class TermLine(cols: Int) {
    var cp = IntArray(cols)
        private set
    var attr = LongArray(cols)
        private set
    /** The text runs on into the next line (autowrap), so copying it should join them. */
    var wrapped = false
    private var marks: MutableMap<Int, String>? = null

    val cols: Int get() = cp.size

    fun set(x: Int, c: Int, a: Long) { cp[x] = c; attr[x] = a; marks?.remove(x) }

    fun addMark(x: Int, mark: Int) {
        val m = marks ?: mutableMapOf<Int, String>().also { marks = it }
        m[x] = (m[x] ?: "") + codePointToString(mark)
    }

    fun marks(x: Int): String? = marks?.get(x)

    fun clear(from: Int, to: Int, a: Long) {
        for (x in from.coerceAtLeast(0) until to.coerceAtMost(cols)) { cp[x] = 0; attr[x] = a }
        marks?.keys?.removeAll { it in from until to }
    }

    /** Moves cells [from, from+n) ... within the line; the gaps are filled by the caller. */
    fun copyCells(src: Int, dst: Int, n: Int) {
        if (n <= 0) return
        cp.copyInto(cp, dst, src, src + n)
        attr.copyInto(attr, dst, src, src + n)
        marks?.let { m ->
            val moved = m.filterKeys { it in src until src + n }
            m.keys.removeAll { it in dst until dst + n }
            moved.forEach { (k, v) -> m[k - src + dst] = v }
        }
    }

    fun resize(cols: Int, fill: Long) {
        if (cols == this.cols) return
        val old = this.cols
        cp = cp.copyOf(cols)
        attr = attr.copyOf(cols).also { if (cols > old) it.fill(fill, old, cols) }
        marks?.keys?.removeAll { it >= cols }
        // a wide character cut in half at the new edge goes
        if (cols in 1..old && CharWidth.of(cp[cols - 1]) == 2 && cp[cols - 1] != WIDE_TAIL) cp[cols - 1] = 0
    }

    fun copy(): TermLine = TermLine(cols).also { l ->
        cp.copyInto(l.cp); attr.copyInto(l.attr); l.wrapped = wrapped; marks?.let { l.marks = it.toMutableMap() }
    }

    /** The text as `tmux capture-pane -p` shows it: blanks as spaces, wide characters once, trailing spaces trimmed. */
    fun text(): String = buildString {
        for (x in 0 until cols) {
            val c = cp[x]
            if (c == WIDE_TAIL) continue
            if (c == 0) append(' ') else appendCp(c)
            marks?.get(x)?.let { append(it) }
        }
    }.trimEnd(' ')

    companion object {
        const val WIDE_TAIL = -1
        fun codePointToString(cp: Int): String = StringBuilder().appendCp(cp).toString()
    }
}

internal fun StringBuilder.appendCp(cp: Int): StringBuilder =
    if (cp < 0x10000) append(cp.toChar()) else {
        val v = cp - 0x10000
        append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
    }
