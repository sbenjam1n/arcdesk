package dev.arcdesk.core.term

/** Things a terminal reports that are not drawing. Called on the thread that calls [Terminal.feed]. */
interface TerminalListener {
    fun bell() {}
    fun titleChanged(title: String) {}
    /** OSC 52 from the server. Whether to honour it is the app's choice (index SSH-09); reading the phone's clipboard is never offered. */
    fun clipboardCopy(selection: String, base64: String) {}
}

enum class MouseTracking { NONE, X10, NORMAL, BUTTON_EVENT, ANY_EVENT }
enum class MouseEncoding { DEFAULT, UTF8, SGR, URXVT }

/**
 * An xterm-compatible terminal emulator (execution plan 4.6, index SSH-02, decision D5: ArcDesk's own).
 * Bytes from the server go to [feed]; the screen is [line] 0 until [rows], with [scrollback] above it.
 * Answers to the server's queries (cursor position, device attributes) go to [respond], which should
 * write them to the shell's input.
 *
 * It follows xterm where terminals differ, and is checked against tmux recordings of real programs
 * (vim, htop, tmux itself, vttest), which agree with xterm on everything those programs use.
 * Not implemented: left/right margins (DECSLRM), double-width lines, 132-column switching (DECCOLM
 * clears the screen as in tmux), sixel, and reflowing lines on resize.
 */
class Terminal(
    cols: Int,
    rows: Int,
    val scrollbackLimit: Int = 10_000,
    private val respond: (ByteArray) -> Unit = {},
) : VtHandler {
    init { require(cols > 0 && rows > 0) { "size $cols×$rows" } }

    var cols = cols
        private set
    var rows = rows
        private set
    var listener: TerminalListener = object : TerminalListener {}

    private val parser = VtParser(this)
    private val main = ArrayList<TermLine>().apply { repeat(rows) { add(TermLine(cols)) } }
    private val alternate = ArrayList<TermLine>().apply { repeat(rows) { add(TermLine(cols)) } }
    private var screen = main
    private val history = ArrayDeque<TermLine>()

    var cursorX = 0
        private set
    var cursorY = 0
        private set
    /** The cursor is past the last column: the next character wraps first (if [autowrap]). */
    var pendingWrap = false
        private set
    private var pen = Attr.PLAIN
    private val charsets = IntArray(4)
    private var gl = 0
    private var top = 0
    private var bottom = rows - 1
    private var tabs = defaultTabs(cols)
    private var lastPrinted = -1
    private val saved = arrayOfNulls<Saved>(2)

    // modes
    var insertMode = false; private set
    var newlineMode = false; private set
    var originMode = false; private set
    var autowrap = true; private set
    var cursorVisible = true; private set
    var cursorBlink = false; private set
    /** DECSCUSR: 0 or 1 blinking block, 2 block, 3 blinking underline, 4 underline, 5 blinking bar, 6 bar. */
    var cursorStyle = 0; private set
    var reverseVideo = false; private set
    var applicationCursorKeys = false; private set
    var applicationKeypad = false; private set
    var bracketedPaste = false; private set
    var focusEvents = false; private set
    var mouseTracking = MouseTracking.NONE; private set
    var mouseEncoding = MouseEncoding.DEFAULT; private set
    /** Mode 2026: the server is in the middle of a frame; a renderer may wait for it to end. */
    var synchronizedOutput = false; private set
    var title = ""; private set
    /** OSC 7: the shell's working directory, as a file: URL. */
    var workingDirectory = ""; private set

    /** The colours reported to OSC 10 and 11 queries (vim asks to choose a light or dark scheme). */
    var defaultForeground = 0xD0D0D0
    var defaultBackground = 0x000000

    private var dirty = BooleanArray(rows) { true }

    val altScreen: Boolean get() = screen === alternate
    val scrollbackSize: Int get() = history.size

    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) = parser.feed(bytes, offset, length)
    fun feed(text: String) = feed(text.encodeToByteArray())

    /** Row [y] of the screen, 0 at the top. */
    fun line(y: Int): TermLine = screen[y]
    /** Scrollback line [i], 0 the oldest. */
    fun scrollbackLine(i: Int): TermLine = history[i]
    /** The screen's text, row by row, as `tmux capture-pane -p` prints it. */
    fun text(): List<String> = screen.map { it.text() }

    /** Rows changed since the last call (for the renderer, 4.7 and 5.7). */
    fun takeDirtyRows(): BooleanArray = dirty.copyOf().also { dirty.fill(false) }

    private fun markDirty(y: Int) { if (y in dirty.indices) dirty[y] = true }
    private fun markDirty(from: Int, to: Int) { for (y in from..to) markDirty(y) }
    private fun markAll() = dirty.fill(true)

    // --- printing ----------------------------------------------------------------------------------

    override fun print(cp: Int) {
        val c = if (cp < 0x80) translate(cp) else cp
        val w = CharWidth.of(c)
        if (w == 0) { addMark(c); return }
        lastPrinted = c
        put(c, w)
    }

    private fun put(c: Int, w: Int) {
        if (pendingWrap) {
            pendingWrap = false
            if (autowrap) wrapLine()
        }
        if (w > cols) return
        if (cursorX + w > cols) {
            if (!autowrap) return                         // a wide character cannot fit in the last column
            wrapLine()
        }
        val l = screen[cursorY]
        if (insertMode) insertCells(l, cursorX, w)
        fixWide(l, cursorX, cursorX + w)
        l.set(cursorX, c, pen)
        if (w == 2) l.set(cursorX + 1, TermLine.WIDE_TAIL, pen)
        markDirty(cursorY)
        if (cursorX + w >= cols) { cursorX = cols - 1; pendingWrap = autowrap } else cursorX += w
    }

    private fun wrapLine() {
        screen[cursorY].wrapped = true
        cursorX = 0
        index()
    }

    /** A combining mark joins the character before the cursor. */
    private fun addMark(c: Int) {
        var x = if (pendingWrap) cursorX else cursorX - 1
        val l = screen[cursorY]
        if (x >= 0 && l.cp[x] == TermLine.WIDE_TAIL) x--
        if (x < 0 || l.cp[x] == 0) return
        l.addMark(x, c)
        markDirty(cursorY)
    }

    private fun translate(c: Int): Int = when (charsets[gl]) {
        CHARSET_DEC_GRAPHICS -> if (c in 0x5F..0x7E) DEC_GRAPHICS[c - 0x5F] else c
        CHARSET_UK -> if (c == '#'.code) 0xA3 else c
        else -> c
    }

    /** Overwriting [from, to) may split a wide character at either end: the remaining half becomes blank. */
    private fun fixWide(l: TermLine, from: Int, to: Int) {
        if (from in 1 until cols && l.cp[from] == TermLine.WIDE_TAIL) l.cp[from - 1] = 0
        if (to in 1 until cols && l.cp[to] == TermLine.WIDE_TAIL) l.cp[to] = 0
    }

    // --- controls ----------------------------------------------------------------------------------

    override fun execute(code: Int) {
        when (code) {
            0x07 -> listener.bell()
            0x08 -> { if (cursorX > 0 && !pendingWrap) cursorX-- else if (pendingWrap) cursorX = (cols - 2).coerceAtLeast(0); pendingWrap = false }
            0x09 -> tabForward(1)
            0x0A, 0x0B, 0x0C -> { pendingWrap = false; index(); if (newlineMode) cursorX = 0 }
            0x0D -> { cursorX = 0; pendingWrap = false }
            0x0E -> gl = 1
            0x0F -> gl = 0
        }
    }

    /** Down a line, scrolling the region if at its bottom. */
    private fun index() {
        if (cursorY == bottom) scrollUp(1) else if (cursorY < rows - 1) cursorY++
    }

    private fun reverseIndex() {
        pendingWrap = false
        if (cursorY == top) scrollDown(1) else if (cursorY > 0) cursorY--
    }

    private fun blank(): TermLine = TermLine(cols).also { val a = Attr.erase(pen); if (a != Attr.PLAIN) it.clear(0, cols, a) }

    private fun scrollUp(n: Int) {
        val count = n.coerceAtMost(bottom - top + 1)
        val toHistory = top == 0 && bottom == rows - 1 && screen === main && scrollbackLimit > 0
        repeat(count) {
            val gone = screen.removeAt(top)
            if (toHistory) { history.addLast(gone); if (history.size > scrollbackLimit) history.removeFirst() }
            screen.add(bottom, blank())
        }
        markDirty(top, bottom)
    }

    private fun scrollDown(n: Int) {
        val count = n.coerceAtMost(bottom - top + 1)
        repeat(count) { screen.removeAt(bottom); screen.add(top, blank()) }
        markDirty(top, bottom)
    }

    private fun tabForward(n: Int) {
        pendingWrap = false
        repeat(n.coerceAtMost(cols)) {                 // more tabs than columns go nowhere further (and 99,999 would be a cheap stall)
            var x = cursorX + 1
            while (x < cols - 1 && !tabs[x]) x++
            cursorX = x.coerceAtMost(cols - 1)
        }
    }

    private fun tabBackward(n: Int) {
        pendingWrap = false
        repeat(n.coerceAtMost(cols)) {
            var x = cursorX - 1
            while (x > 0 && !tabs[x]) x--
            cursorX = x.coerceAtLeast(0)
        }
    }

    // --- escape sequences --------------------------------------------------------------------------

    override fun esc(intermediates: Int, final: Char) {
        when (intermediates) {
            0 -> when (final) {
                '7' -> saveCursor()
                '8' -> restoreCursor()
                'D' -> { pendingWrap = false; index() }
                'E' -> { pendingWrap = false; index(); cursorX = 0 }
                'H' -> tabs[cursorX] = true
                'M' -> reverseIndex()
                'c' -> reset()
                '=' -> applicationKeypad = true
                '>' -> applicationKeypad = false
            }
            '('.code, ')'.code, '*'.code, '+'.code -> charsets["()*+".indexOf(intermediates.toChar())] = when (final) {
                '0' -> CHARSET_DEC_GRAPHICS
                'A' -> CHARSET_UK
                else -> CHARSET_ASCII
            }
            '#'.code -> if (final == '8') alignmentTest()
        }
    }

    override fun csi(params: CsiParams, prefix: Char, intermediates: Int, final: Char) {
        val p = params
        if (intermediates != 0) { csiWithIntermediates(p, prefix, intermediates, final); return }
        when (prefix) {
            '?' -> when (final) {
                'h' -> for (i in 0 until p.size) decMode(p[i], true)
                'l' -> for (i in 0 until p.size) decMode(p[i], false)
                'J' -> eraseDisplay(p.at(0, 0))
                'K' -> eraseLine(p.at(0, 0))
                'n' -> if (p[0] == 6) reply("\u001b[?${reportRow()};${cursorX + 1}R")
            }
            '>' -> when (final) {
                'c' -> reply("\u001b[>1;10;0c")
                'q' -> reply("\u001bP>|ArcDesk\u001b\\")
            }
            0.toChar() -> csiPlain(p, final)
        }
    }

    private fun csiPlain(p: CsiParams, final: Char) {
        when (final) {
            '@' -> { val l = screen[cursorY]; insertCells(l, cursorX, p.count(0)); markDirty(cursorY); pendingWrap = false }
            'A' -> { cursorY = (cursorY - p.count(0)).coerceAtLeast(if (cursorY >= top) top else 0); pendingWrap = false }
            'B', 'e' -> { cursorY = (cursorY + p.count(0)).coerceAtMost(if (cursorY <= bottom) bottom else rows - 1); pendingWrap = false }
            'C', 'a' -> { cursorX = (cursorX + p.count(0)).coerceAtMost(cols - 1); pendingWrap = false }
            'D' -> { cursorX = (cursorX - p.count(0)).coerceAtLeast(0); pendingWrap = false }
            'E' -> { cursorY = (cursorY + p.count(0)).coerceAtMost(if (cursorY <= bottom) bottom else rows - 1); cursorX = 0; pendingWrap = false }
            'F' -> { cursorY = (cursorY - p.count(0)).coerceAtLeast(if (cursorY >= top) top else 0); cursorX = 0; pendingWrap = false }
            'G', '`' -> { cursorX = (p.count(0) - 1).coerceIn(0, cols - 1); pendingWrap = false }
            'H', 'f' -> moveTo(p.count(1) - 1, p.count(0) - 1)
            'I' -> tabForward(p.count(0))
            'J' -> eraseDisplay(p.at(0, 0))
            'K' -> eraseLine(p.at(0, 0))
            'L' -> insertLines(p.count(0))
            'M' -> deleteLines(p.count(0))
            'P' -> deleteCells(p.count(0))
            'S' -> scrollUp(p.count(0))
            'T' -> if (p.size <= 1) scrollDown(p.count(0))
            'X' -> { val l = screen[cursorY]; eraseCells(l, cursorX, cursorX + p.count(0)); markDirty(cursorY); pendingWrap = false }
            'Z' -> tabBackward(p.count(0))
            'b' -> if (lastPrinted >= 0) { val w = CharWidth.of(lastPrinted); repeat(p.count(0).coerceAtMost(cols * rows)) { put(lastPrinted, w) } }
            'c' -> if (p.at(0, 0) == 0) reply("\u001b[?62;22c")
            'd' -> moveTo(cursorX, p.count(0) - 1)
            'g' -> when (p.at(0, 0)) { 0 -> tabs[cursorX] = false; 3 -> tabs.fill(false) }
            'h' -> for (i in 0 until p.size) ansiMode(p[i], true)
            'l' -> for (i in 0 until p.size) ansiMode(p[i], false)
            'm' -> sgr(p)
            'n' -> when (p.at(0, 0)) { 5 -> reply("\u001b[0n"); 6 -> reply("\u001b[${reportRow()};${cursorX + 1}R") }
            'r' -> setScrollRegion(p.at(0, 0), p.at(1, 0))
            's' -> saveCursor()
            't' -> if (p[0] == 18) reply("\u001b[8;$rows;${cols}t")
            'u' -> restoreCursor()
        }
    }

    private fun csiWithIntermediates(p: CsiParams, prefix: Char, intermediates: Int, final: Char) {
        when {
            intermediates == ' '.code && final == 'q' && prefix == 0.toChar() -> {
                cursorStyle = p.at(0, 0).coerceIn(0, 6)
                cursorBlink = cursorStyle == 0 || cursorStyle % 2 == 1
            }
            intermediates == '!'.code && final == 'p' -> softReset()
            intermediates == '$'.code && final == 'p' -> {                // DECRQM
                val mode = p.at(0, 0)
                val state = if (prefix == '?') decModeState(mode) else ansiModeState(mode)
                reply("\u001b[${if (prefix == '?') "?" else ""}$mode;$state\$y")
            }
        }
    }

    private fun reportRow() = if (originMode) cursorY - top + 1 else cursorY + 1

    private fun moveTo(x: Int, y: Int) {
        cursorX = x.coerceIn(0, cols - 1)
        cursorY = if (originMode) (y + top).coerceIn(top, bottom) else y.coerceIn(0, rows - 1)
        pendingWrap = false
    }

    // --- erasing, inserting, deleting --------------------------------------------------------------

    /** Erases [from, to) of [l] with the background colour; a wide character split at either end goes whole. */
    private fun eraseCells(l: TermLine, from: Int, to: Int) {
        var a = from.coerceIn(0, cols)
        var b = to.coerceIn(0, cols)
        if (a in 1 until cols && l.cp[a] == TermLine.WIDE_TAIL) a--
        if (b in 1 until cols && l.cp[b] == TermLine.WIDE_TAIL) b++
        l.clear(a, b, Attr.erase(pen))
        if (b >= cols) l.wrapped = false
    }

    private fun eraseLine(mode: Int) {
        val l = screen[cursorY]
        when (mode) {
            0 -> eraseCells(l, cursorX, cols)
            1 -> eraseCells(l, 0, cursorX + 1)
            2 -> eraseCells(l, 0, cols)
            else -> return
        }
        markDirty(cursorY)
        pendingWrap = false
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> { eraseCells(screen[cursorY], cursorX, cols); for (y in cursorY + 1 until rows) eraseCells(screen[y], 0, cols); markDirty(cursorY, rows - 1) }
            1 -> { for (y in 0 until cursorY) eraseCells(screen[y], 0, cols); eraseCells(screen[cursorY], 0, cursorX + 1); markDirty(0, cursorY) }
            2 -> { for (y in 0 until rows) eraseCells(screen[y], 0, cols); markAll() }
            3 -> history.clear()
            else -> return
        }
        pendingWrap = false
    }

    private fun insertCells(l: TermLine, x: Int, n0: Int) {
        val n = n0.coerceAtMost(cols - x)
        fixWide(l, x, x)
        l.copyCells(x, x + n, cols - x - n)
        l.clear(x, x + n, Attr.erase(pen))
        // a wide character pushed half off the end goes
        if (l.cp[cols - 1] != TermLine.WIDE_TAIL && CharWidth.of(l.cp[cols - 1]) == 2) l.cp[cols - 1] = 0
    }

    private fun deleteCells(n0: Int) {
        val l = screen[cursorY]
        val n = n0.coerceAtMost(cols - cursorX)
        fixWide(l, cursorX, cursorX + n)
        l.copyCells(cursorX + n, cursorX, cols - cursorX - n)
        l.clear(cols - n, cols, Attr.erase(pen))
        markDirty(cursorY)
        pendingWrap = false
    }

    private fun insertLines(n: Int) {
        if (cursorY !in top..bottom) return
        repeat(n.coerceAtMost(bottom - cursorY + 1)) { screen.removeAt(bottom); screen.add(cursorY, blank()) }
        markDirty(cursorY, bottom)
        cursorX = 0; pendingWrap = false
    }

    private fun deleteLines(n: Int) {
        if (cursorY !in top..bottom) return
        repeat(n.coerceAtMost(bottom - cursorY + 1)) { screen.removeAt(cursorY); screen.add(bottom, blank()) }
        markDirty(cursorY, bottom)
        cursorX = 0; pendingWrap = false
    }

    private fun setScrollRegion(t: Int, b: Int) {
        val newTop = (if (t <= 0) 1 else t) - 1
        val newBottom = (if (b <= 0 || b > rows) rows else b) - 1
        if (newTop >= newBottom) return
        top = newTop; bottom = newBottom
        moveTo(0, 0)
    }

    private fun alignmentTest() {
        top = 0; bottom = rows - 1
        for (l in screen) for (x in 0 until cols) l.set(x, 'E'.code, Attr.PLAIN)
        markAll()
        moveTo(0, 0)
    }

    // --- modes -------------------------------------------------------------------------------------

    private fun ansiMode(mode: Int, on: Boolean) {
        when (mode) { 4 -> insertMode = on; 20 -> newlineMode = on }
    }

    private fun ansiModeState(mode: Int): Int = when (mode) { 4 -> if (insertMode) 1 else 2; 20 -> if (newlineMode) 1 else 2; else -> 0 }

    private fun decMode(mode: Int, on: Boolean) {
        when (mode) {
            1 -> applicationCursorKeys = on
            3 -> { top = 0; bottom = rows - 1; eraseDisplay(2); moveTo(0, 0) }   // DECCOLM: no 132 columns; clears as tmux does
            5 -> { reverseVideo = on; markAll() }
            6 -> { originMode = on; moveTo(0, 0) }
            7 -> { autowrap = on; if (!on) pendingWrap = false }
            9 -> mouseTracking = if (on) MouseTracking.X10 else MouseTracking.NONE
            12 -> cursorBlink = on
            25 -> cursorVisible = on
            47, 1047 -> if (on) enterAlternate(saveCursor = false) else leaveAlternate(restoreCursor = false)
            1048 -> if (on) saveCursor() else restoreCursor()
            1049 -> if (on) enterAlternate(saveCursor = true) else leaveAlternate(restoreCursor = true)
            66 -> applicationKeypad = on
            1000 -> mouseTracking = if (on) MouseTracking.NORMAL else MouseTracking.NONE
            1002 -> mouseTracking = if (on) MouseTracking.BUTTON_EVENT else MouseTracking.NONE
            1003 -> mouseTracking = if (on) MouseTracking.ANY_EVENT else MouseTracking.NONE
            1004 -> focusEvents = on
            1005 -> mouseEncoding = if (on) MouseEncoding.UTF8 else MouseEncoding.DEFAULT
            1006 -> mouseEncoding = if (on) MouseEncoding.SGR else MouseEncoding.DEFAULT
            1015 -> mouseEncoding = if (on) MouseEncoding.URXVT else MouseEncoding.DEFAULT
            2004 -> bracketedPaste = on
            2026 -> synchronizedOutput = on
        }
    }

    private fun decModeState(mode: Int): Int {
        fun s(b: Boolean) = if (b) 1 else 2
        return when (mode) {
            1 -> s(applicationCursorKeys); 5 -> s(reverseVideo); 6 -> s(originMode); 7 -> s(autowrap)
            12 -> s(cursorBlink); 25 -> s(cursorVisible); 47, 1047, 1049 -> s(altScreen); 66 -> s(applicationKeypad)
            9 -> s(mouseTracking == MouseTracking.X10); 1000 -> s(mouseTracking == MouseTracking.NORMAL)
            1002 -> s(mouseTracking == MouseTracking.BUTTON_EVENT); 1003 -> s(mouseTracking == MouseTracking.ANY_EVENT)
            1004 -> s(focusEvents); 1006 -> s(mouseEncoding == MouseEncoding.SGR); 2004 -> s(bracketedPaste); 2026 -> s(synchronizedOutput)
            else -> 0
        }
    }

    private fun enterAlternate(saveCursor: Boolean) {
        if (screen === alternate) return
        if (saveCursor) saveCursor()
        screen = alternate
        for (l in alternate) { l.clear(0, cols, Attr.PLAIN); l.wrapped = false }
        markAll()
    }

    private fun leaveAlternate(restoreCursor: Boolean) {
        if (screen !== alternate) return
        screen = main
        if (restoreCursor) restoreCursor()
        markAll()
    }

    private class Saved(val x: Int, val y: Int, val pendingWrap: Boolean, val pen: Long, val charsets: IntArray, val gl: Int, val originMode: Boolean)

    private fun saveCursor() {
        saved[if (altScreen) 1 else 0] = Saved(cursorX, cursorY, pendingWrap, pen, charsets.copyOf(), gl, originMode)
    }

    private fun restoreCursor() {
        val s = saved[if (altScreen) 1 else 0]
        if (s == null) { pen = Attr.PLAIN; charsets.fill(CHARSET_ASCII); gl = 0; originMode = false; moveTo(0, 0); return }
        pen = s.pen; s.charsets.copyInto(charsets); gl = s.gl; originMode = s.originMode
        cursorX = s.x.coerceIn(0, cols - 1); cursorY = s.y.coerceIn(0, rows - 1)
        pendingWrap = s.pendingWrap && cursorX == cols - 1
    }

    private fun softReset() {
        cursorVisible = true; insertMode = false; originMode = false; autowrap = true
        applicationKeypad = false; applicationCursorKeys = false
        top = 0; bottom = rows - 1
        charsets.fill(CHARSET_ASCII); gl = 0; pen = Attr.PLAIN
        saved[0] = null; saved[1] = null
        pendingWrap = false
    }

    /** RIS: everything back to the start, except the scrollback. */
    fun reset() {
        softReset()
        if (altScreen) screen = main
        for (l in main) { l.clear(0, cols, Attr.PLAIN); l.wrapped = false }
        for (l in alternate) { l.clear(0, cols, Attr.PLAIN); l.wrapped = false }
        tabs = defaultTabs(cols)
        newlineMode = false; reverseVideo = false; bracketedPaste = false; focusEvents = false; synchronizedOutput = false
        mouseTracking = MouseTracking.NONE; mouseEncoding = MouseEncoding.DEFAULT
        cursorStyle = 0; cursorBlink = false; title = ""; lastPrinted = -1
        cursorX = 0; cursorY = 0
        markAll()
    }

    // --- attributes --------------------------------------------------------------------------------

    private fun sgr(p: CsiParams) {
        if (p.size == 0) { pen = Attr.PLAIN; return }
        var i = 0
        while (i < p.size) {
            var subs = 0
            while (p.isSub(i + 1 + subs)) subs++
            when (val v = p.at(i, 0)) {
                0 -> pen = Attr.PLAIN
                1 -> pen = pen or Attr.BOLD
                2 -> pen = pen or Attr.DIM
                3 -> pen = pen or Attr.ITALIC
                4 -> pen = Attr.withUnderline(pen, if (subs > 0) p.at(i + 1, 1).coerceIn(0, 5) else 1)
                5, 6 -> pen = pen or Attr.BLINK
                7 -> pen = pen or Attr.INVERSE
                8 -> pen = pen or Attr.HIDDEN
                9 -> pen = pen or Attr.STRIKE
                21 -> pen = Attr.withUnderline(pen, 2)
                22 -> pen = pen and (Attr.BOLD or Attr.DIM).inv()
                23 -> pen = pen and Attr.ITALIC.inv()
                24 -> pen = Attr.withUnderline(pen, 0)
                25 -> pen = pen and Attr.BLINK.inv()
                27 -> pen = pen and Attr.INVERSE.inv()
                28 -> pen = pen and Attr.HIDDEN.inv()
                29 -> pen = pen and Attr.STRIKE.inv()
                in 30..37 -> pen = Attr.withFg(pen, Attr.indexed(v - 30))
                39 -> pen = Attr.withFg(pen, Attr.DEFAULT_COLOR)
                in 40..47 -> pen = Attr.withBg(pen, Attr.indexed(v - 40))
                49 -> pen = Attr.withBg(pen, Attr.DEFAULT_COLOR)
                53 -> pen = pen or Attr.OVERLINE
                55 -> pen = pen and Attr.OVERLINE.inv()
                in 90..97 -> pen = Attr.withFg(pen, Attr.indexed(v - 90 + 8))
                in 100..107 -> pen = Attr.withBg(pen, Attr.indexed(v - 100 + 8))
                38, 48, 58 -> {
                    val (color, used) = extendedColor(p, i, subs)
                    if (color != null) when (v) { 38 -> pen = Attr.withFg(pen, color); 48 -> pen = Attr.withBg(pen, color) }
                    i += used
                    continue
                }
            }
            i += 1 + subs
        }
    }

    /** `38;5;n`, `38;2;r;g;b`, `38:5:n`, `38:2::r:g:b` or `38:2:r:g:b`. Returns the colour and how many parameters it used. */
    private fun extendedColor(p: CsiParams, i: Int, subs: Int): Pair<Int?, Int> {
        fun c(k: Int) = p.at(k, 0).coerceIn(0, 255)
        if (subs > 0) {
            val color = when (p.at(i + 1, -1)) {
                5 -> if (subs >= 2) Attr.indexed(c(i + 2)) else null
                2 -> if (subs >= 5) Attr.rgb(c(i + 3), c(i + 4), c(i + 5)) else if (subs >= 4) Attr.rgb(c(i + 2), c(i + 3), c(i + 4)) else null
                else -> null
            }
            return color to 1 + subs
        }
        return when (p.at(i + 1, -1)) {
            5 -> Attr.indexed(c(i + 2)) to 3
            2 -> Attr.rgb(c(i + 2), c(i + 3), c(i + 4)) to 5
            else -> null to 2
        }
    }

    // --- strings -----------------------------------------------------------------------------------

    override fun osc(data: String, bel: Boolean) {
        val semi = data.indexOf(';')
        val cmd = (if (semi < 0) data else data.substring(0, semi)).toIntOrNull() ?: return
        val arg = if (semi < 0) "" else data.substring(semi + 1)
        val end = if (bel) "\u0007" else "\u001b\\"
        when (cmd) {
            0, 2 -> { title = arg; listener.titleChanged(arg) }
            7 -> workingDirectory = arg
            10, 11 -> if (arg == "?") reply("\u001b]$cmd;${xcolor(if (cmd == 10) defaultForeground else defaultBackground)}$end")
            52 -> {
                val sel = arg.substringBefore(';', "")
                val payload = arg.substringAfter(';', "")
                if (payload != "?") listener.clipboardCopy(sel.ifEmpty { "s0" }, payload)
            }
        }
    }

    override fun dcs(params: CsiParams, prefix: Char, intermediates: Int, final: Char, data: String) {
        when {
            intermediates == '$'.code && final == 'q' -> reply(when (data) {   // DECRQSS
                "m" -> "\u001bP1\$r${sgrOf(pen)}m\u001b\\"
                "r" -> "\u001bP1\$r${top + 1};${bottom + 1}r\u001b\\"
                " q" -> "\u001bP1\$r$cursorStyle q\u001b\\"
                else -> "\u001bP0\$r\u001b\\"
            })
            intermediates == '+'.code && final == 'q' -> reply("\u001bP0+r\u001b\\")   // XTGETTCAP: nothing to report
        }
    }

    private fun xcolor(rgb: Int): String {
        fun h(v: Int) = (v and 0xFF).toString(16).padStart(2, '0').let { it + it }
        return "rgb:${h(rgb shr 16)}/${h(rgb shr 8)}/${h(rgb)}"
    }

    private fun reply(s: String) = respond(s.encodeToByteArray())

    // --- size --------------------------------------------------------------------------------------

    /**
     * Changes the size. Lines are cut or padded, not reflowed. When rows go, blank lines at the bottom go
     * first, then lines from the top, which the main screen keeps in its scrollback.
     */
    fun resize(newCols: Int, newRows: Int) {
        require(newCols > 0 && newRows > 0) { "size $newCols×$newRows" }
        if (newCols == cols && newRows == rows) return
        for (s in listOf(main, alternate)) {
            val active = s === screen
            for (l in s) l.resize(newCols, Attr.PLAIN)
            if (newRows < rows) {
                var excess = rows - newRows
                val cursorRow = if (active) cursorY else saved[if (s === alternate) 1 else 0]?.y ?: 0
                while (excess > 0 && s.size - 1 > cursorRow && s.last().text().isEmpty()) { s.removeAt(s.size - 1); excess-- }
                var fromTop = 0
                while (excess > 0) {
                    val gone = s.removeAt(0)
                    if (s === main && scrollbackLimit > 0) { gone.resize(newCols, Attr.PLAIN); history.addLast(gone); if (history.size > scrollbackLimit) history.removeFirst() }
                    excess--; fromTop++
                }
                if (active) cursorY -= fromTop
                val i = if (s === alternate) 1 else 0
                saved[i]?.let { saved[i] = Saved(it.x, (it.y - fromTop).coerceAtLeast(0), it.pendingWrap, it.pen, it.charsets, it.gl, it.originMode) }
            }
            while (s.size < newRows) s.add(TermLine(newCols))
        }
        for (l in history) l.resize(newCols, Attr.PLAIN)
        val oldCols = cols
        cols = newCols; rows = newRows
        tabs = BooleanArray(newCols) { if (it < oldCols) tabs[it] else it % 8 == 0 && it > 0 }
        top = 0; bottom = newRows - 1
        cursorX = cursorX.coerceIn(0, newCols - 1); cursorY = cursorY.coerceIn(0, newRows - 1)
        pendingWrap = false
        dirty = BooleanArray(newRows) { true }
    }

    companion object {
        private const val CHARSET_ASCII = 0
        private const val CHARSET_DEC_GRAPHICS = 1
        private const val CHARSET_UK = 2

        /** DEC Special Graphics, 0x5F to 0x7E: line drawing and symbols. */
        private val DEC_GRAPHICS = intArrayOf(
            0x00A0, 0x25C6, 0x2592, 0x2409, 0x240C, 0x240D, 0x240A, 0x00B0, 0x00B1, 0x2424, 0x240B, 0x2518, 0x2510, 0x250C, 0x2514, 0x253C,
            0x23BA, 0x23BB, 0x2500, 0x23BC, 0x23BD, 0x251C, 0x2524, 0x2534, 0x252C, 0x2502, 0x2264, 0x2265, 0x03C0, 0x2260, 0x00A3, 0x00B7,
        )

        private fun defaultTabs(cols: Int) = BooleanArray(cols) { it % 8 == 0 && it > 0 }

        /** The SGR parameters that recreate [a], for DECRQSS and for tests. */
        fun sgrOf(a: Long): String = buildList {
            add("0")
            if (a and Attr.BOLD != 0L) add("1"); if (a and Attr.DIM != 0L) add("2"); if (a and Attr.ITALIC != 0L) add("3")
            when (Attr.underline(a)) { 0 -> {}; 1 -> add("4"); else -> add("4:${Attr.underline(a)}") }
            if (a and Attr.BLINK != 0L) add("5"); if (a and Attr.INVERSE != 0L) add("7"); if (a and Attr.HIDDEN != 0L) add("8")
            if (a and Attr.STRIKE != 0L) add("9"); if (a and Attr.OVERLINE != 0L) add("53")
            fun color(c: Int, base: Int) = when {
                Attr.isIndexed(c) -> if (Attr.index(c) < 8) add("${base + Attr.index(c)}") else add("${base + 8};5;${Attr.index(c)}")
                Attr.isRgb(c) -> add("${base + 8};2;${(Attr.rgbValue(c) shr 16) and 0xFF};${(Attr.rgbValue(c) shr 8) and 0xFF};${Attr.rgbValue(c) and 0xFF}")
                else -> {}
            }
            color(Attr.fg(a), 30); color(Attr.bg(a), 40)
        }.joinToString(";")
    }
}
