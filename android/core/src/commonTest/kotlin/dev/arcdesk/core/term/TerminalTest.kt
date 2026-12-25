package dev.arcdesk.core.term

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VtParserTest {
    private class Log : VtHandler {
        val events = mutableListOf<String>()
        override fun print(cp: Int) { events += "print ${cp.toString(16)}" }
        override fun execute(code: Int) { events += "exec $code" }
        override fun csi(params: CsiParams, prefix: Char, intermediates: Int, final: Char) {
            events += "csi ${if (prefix == 0.toChar()) "" else prefix.toString()}$params ${if (intermediates == 0) "" else intermediates.toChar().toString()}$final"
        }
        override fun esc(intermediates: Int, final: Char) { events += "esc ${if (intermediates == 0) "" else intermediates.toChar().toString()}$final" }
        override fun osc(data: String, bel: Boolean) { events += "osc $data ${if (bel) "bel" else "st"}" }
        override fun dcs(params: CsiParams, prefix: Char, intermediates: Int, final: Char, data: String) { events += "dcs ${intermediates.toChar()}$final $data" }
    }

    private fun parse(vararg pieces: ByteArray): List<String> = Log().also { l -> VtParser(l).also { p -> pieces.forEach { p.feed(it) } } }.events
    private fun parse(s: String) = parse(s.encodeToByteArray())

    @Test fun parametersSubParametersAndMarkers() {
        assertEquals(listOf("csi 1;2 H", "csi ;5 H", "csi ?1049 h", "csi 38:2::255:0:0 m", "csi 2  q"),
            parse("\u001b[1;2H\u001b[;5H\u001b[?1049h\u001b[38:2::255:0:0m\u001b[2 q"), "the space before q is an intermediate")
    }

    @Test fun aSequenceSplitAnywhereParsesTheSame() {
        val s = "a\u001b[1;31mé日\u001b]0;title\u0007\u001b(0q\u001b[?25l🙂".encodeToByteArray()
        val whole = parse(s)
        for (cut in 1 until s.size) assertEquals(whole, parse(s.copyOfRange(0, cut), s.copyOfRange(cut, s.size)), "split at $cut")
        assertEquals(whole, parse(*s.map { byteArrayOf(it) }.toTypedArray()), "one byte at a time")
    }

    @Test fun invalidUtf8PrintsReplacementCharacters() {
        // a lone continuation byte, a truncated sequence followed by ASCII, an overlong encoding, a surrogate
        val bytes = byteArrayOf(0x80.toByte(), 0xE6.toByte(), 0x97.toByte(), 'x'.code.toByte(), 0xC0.toByte(), 0xAF.toByte(), 0xED.toByte(), 0xA0.toByte(), 0x80.toByte())
        assertEquals(listOf("print fffd", "print fffd", "print 78", "print fffd", "print fffd", "print fffd"), parse(bytes))
    }

    @Test fun stringsEndWithBelOrStAndCanCancels() {
        assertEquals(listOf("osc 2;a title bel", "osc 52;c;aGk= st", "esc \\"), parse("\u001b]2;a title\u0007\u001b]52;c;aGk=\u001b\\"))
        assertEquals(listOf("print 41"), parse("\u001b]2;never\u0018A"), "CAN abandons the string")
        assertEquals(listOf("dcs \$q m", "esc \\"), parse("\u001bP\$qm\u001b\\"))
        assertEquals(listOf("print 42"), parse("\u001b_apc ignored\u001b\\B").filter { it.startsWith("print") })
    }

    @Test fun anOverlongOscIsDropped() {
        val events = parse("\u001b]2;" + "x".repeat(VtParser.MAX_OSC + 10) + "\u0007ok")
        assertEquals(listOf("print 6f", "print 6b"), events)
    }
}

class TerminalTest {
    private fun term(cols: Int = 20, rows: Int = 5, replies: MutableList<String>? = null) =
        Terminal(cols, rows, scrollbackLimit = 100) { replies?.add(it.decodeToString()) }

    @Test fun printsWrapsAndScrollsIntoTheScrollback() {
        val t = term(10, 3)
        t.feed("0123456789abc\r\nline2\r\nline3\r\nline4")
        assertEquals(listOf("abc", "line2", "line3", "line4"), (0 until t.scrollbackSize).map { t.scrollbackLine(it).text() }.takeLast(1) + t.text())
        assertEquals("0123456789", t.scrollbackLine(0).text())
        assertTrue(t.scrollbackLine(0).wrapped, "the first line wrapped into the second")
        assertEquals(5 to 2, t.cursorX to t.cursorY)
    }

    @Test fun pendingWrapAtTheLastColumn() {
        val t = term(5, 2)
        t.feed("abcde")
        assertTrue(t.pendingWrap); assertEquals(4, t.cursorX)
        t.feed("\b")                                                 // xterm: back to the column before the last
        assertEquals(3, t.cursorX)
        t.feed("XY")
        assertEquals(listOf("abcXY", ""), t.text())
        t.feed("Z")
        assertEquals(listOf("abcXY", "Z"), t.text())
    }

    @Test fun wideCharactersAndTheirHalves() {
        val t = term(6, 2)
        t.feed("a日b")
        assertEquals("a日b", t.line(0).text())
        assertEquals(TermLine.WIDE_TAIL, t.line(0).cp[2])
        t.feed("\u001b[1;3HX")                                       // over the right half: the left half goes too
        assertEquals("a Xb", t.line(0).text())
        t.feed("\u001b[2;6H日")                                      // does not fit in the last column: wraps, scrolling
        assertEquals(listOf("", "日"), t.text())
        assertEquals("a Xb", t.scrollbackLine(0).text())
    }

    @Test fun combiningMarksJoinThePreviousCharacter() {
        val t = term()
        t.feed("café x⃝")
        assertEquals("cafe\u0301 x\u20dd", t.line(0).text())
        assertEquals(6, t.cursorX, "six cells: c a f e+mark space x+mark")
    }

    @Test fun answersQueries() {
        val replies = mutableListOf<String>()
        val t = term(replies = replies)
        t.feed("\u001b[3;4H\u001b[6n\u001b[5n\u001b[c\u001b[>c\u001b]11;?\u0007\u001b]10;?\u001b\\\u001b[18t\u001b[?2004h\u001b[?2004\$p\u001b[1;31m\u001bP\$qm\u001b\\")
        assertEquals(listOf("\u001b[3;4R", "\u001b[0n", "\u001b[?62;22c", "\u001b[>1;10;0c", "\u001b]11;rgb:0000/0000/0000\u0007",
            "\u001b]10;rgb:d0d0/d0d0/d0d0\u001b\\", "\u001b[8;5;20t", "\u001b[?2004;1\$y", "\u001bP1\$r0;1;31m\u001b\\"), replies)
    }

    @Test fun titleClipboardAndBell() {
        val events = mutableListOf<String>()
        val t = term()
        t.listener = object : TerminalListener {
            override fun bell() { events += "bell" }
            override fun titleChanged(title: String) { events += "title $title" }
            override fun clipboardCopy(selection: String, base64: String) { events += "copy $selection $base64" }
        }
        t.feed("\u0007\u001b]0;vim - notes\u0007\u001b]52;c;aGVsbG8=\u0007\u001b]52;c;?\u0007")
        assertEquals(listOf("bell", "title vim - notes", "copy c aGVsbG8="), events, "a clipboard read request is ignored")
    }

    @Test fun alternateScreenKeepsTheMainOne() {
        val t = term(10, 3)
        t.feed("shell\r\n\$ ")
        t.feed("\u001b[?1049h\u001b[2J\u001b[Hvim")
        assertTrue(t.altScreen); assertEquals(listOf("vim", "", ""), t.text())
        t.feed("\u001b[?1049l")
        assertEquals(listOf("shell", "$", ""), t.text())
        assertEquals(2 to 1, t.cursorX to t.cursorY)
    }

    @Test fun scrollRegionsInsertAndDelete() {
        val t = term(5, 5)
        t.feed("1\r\n2\r\n3\r\n4\r\n5\u001b[2;4r\u001b[4;1H\n")       // scroll only rows 2–4
        assertEquals(listOf("1", "3", "4", "", "5"), t.text())
        assertEquals(0, t.scrollbackSize, "a partial region never scrolls into the scrollback")
        t.feed("\u001b[2;1H\u001b[L")
        assertEquals(listOf("1", "", "3", "4", "5"), t.text())
        t.feed("\u001b[M\u001b[M")
        assertEquals(listOf("1", "4", "", "", "5"), t.text())
        t.feed("\u001b[r\u001b[1;1Habcde\u001b[1;2H\u001b[2P\u001b[2@")
        assertEquals("a  de", t.line(0).text())
    }

    @Test fun eraseUsesTheBackgroundColour() {
        val t = term(6, 2)
        t.feed("\u001b[44mab\u001b[K\u001b[0m")
        assertEquals(Attr.indexed(4), Attr.bg(t.line(0).attr[5]))
        assertEquals(Attr.DEFAULT_COLOR, Attr.fg(t.line(0).attr[5]))
    }

    @Test fun lineDrawingCharset() {
        val t = term()
        t.feed("\u001b(0lqk\u001b(B lqk \u000ex\u000f \u001b)0\u000ex\u000fx")   // SO uses G1, which is ASCII until set (as in xterm)
        assertEquals("┌─┐ lqk x │x", t.line(0).text())
    }

    @Test fun resizeKeepsTheCursorLineAndUsesTheScrollback() {
        val t = term(10, 4)
        t.feed("a\r\nb\r\nc\r\nd")
        t.resize(8, 2)
        assertEquals(listOf("c", "d"), t.text())
        assertEquals(listOf("a", "b"), (0 until t.scrollbackSize).map { t.scrollbackLine(it).text() })
        assertEquals(1 to 1, t.cursorX to t.cursorY)
        t.resize(12, 3)
        assertEquals(listOf("c", "d", ""), t.text())
        t.feed("\u001b[3;12Hz")
        assertEquals("           z", t.line(2).text())
    }

    /** Found while fuzzing (3.11): tab counts up to 99,999 each looped that often; now at most one pass across the line. */
    @Test fun hugeTabCountsStopAtTheEdges() {
        val t = term(20, 2)
        repeat(2000) { t.feed("\u001b[99999I") }
        assertEquals(19, t.cursorX)
        repeat(2000) { t.feed("\u001b[99999Z") }
        assertEquals(0, t.cursorX)
        t.feed("\u001b[2I")
        assertEquals(16, t.cursorX, "tab stops every 8 columns")
    }

    @Test fun repeatsTheLastCharacter() {
        val t = term()
        t.feed("-\u001b[9b|")
        assertEquals("----------|", t.line(0).text())
    }

    @Test fun survivesRandomInput() {
        // a hostile or broken server: random bytes, and random fragments of real sequences, with resizes
        val r = Random(42)
        val fragments = listOf("\u001b[", "\u001b]", "\u001bP", "\u001b(0", "?1049h", "?1049l", ";", "38:2:", "m", "H", "r", "J", "K", "L", "M",
            "@", "P", "b", "\u0007", "\u001b\\", "日", "́", "\r\n", "\t", "\u001b#8", "\u001b7", "\u001b8", "\u001bM", "99999", "S", "T")
        val t = Terminal(30, 8, scrollbackLimit = 50)
        repeat(4000) { i ->
            if (i % 2 == 0) t.feed(r.nextBytes(r.nextInt(1, 64)))
            else t.feed(List(r.nextInt(1, 12)) { fragments[r.nextInt(fragments.size)] }.joinToString(""))
            if (i % 500 == 0) t.resize(r.nextInt(1, 60), r.nextInt(1, 20))
            assertTrue(t.cursorX in 0 until t.cols && t.cursorY in 0 until t.rows, "cursor ${t.cursorX},${t.cursorY} outside ${t.cols}x${t.rows}")
        }
        for (y in 0 until t.rows) assertEquals(t.cols, t.line(y).cols)
        assertTrue(t.scrollbackSize <= 50)
    }
}
