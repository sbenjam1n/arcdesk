package dev.arcdesk.core.term

/** What [VtParser] recognises, in the order it arrives. */
interface VtHandler {
    /** A printable character (a Unicode code point). */
    fun print(cp: Int)
    /** A C0 control: BEL, BS, HT, LF, VT, FF, CR, SO, SI and the rest. */
    fun execute(code: Int)
    /** `ESC [ ... final`. [prefix] is the private marker (`?`, `>`, `=`, `<`) or 0; [intermediates] packs up to two bytes, see [VtParser.intermediate]. */
    fun csi(params: CsiParams, prefix: Char, intermediates: Int, final: Char)
    /** `ESC intermediates final`, for example `ESC 7`, `ESC ( 0`, `ESC # 8`. */
    fun esc(intermediates: Int, final: Char)
    /** `ESC ] data BEL` or `ESC ] data ESC \`. [bel]: it ended with BEL, so an answer should too. */
    fun osc(data: String, bel: Boolean)
    /** `ESC P params intermediates final data ESC \`. */
    fun dcs(params: CsiParams, prefix: Char, intermediates: Int, final: Char, data: String) {}
}

/**
 * Numeric parameters of a control sequence, with colon sub-parameters (`38:2::255:0:0`). A missing
 * parameter (`CSI ;5H`) reads as -1.
 */
class CsiParams {
    private val values = IntArray(MAX)
    private val subs = BooleanArray(MAX)
    var size = 0
        private set

    operator fun get(i: Int): Int = if (i < size) values[i] else -1
    /** Parameter [i], or [default] if it is missing. */
    fun at(i: Int, default: Int): Int = get(i).let { if (it < 0) default else it }
    /** A count: missing or 0 means 1 (cursor movement, insert, delete). */
    fun count(i: Int): Int = get(i).let { if (it <= 0) 1 else it }
    /** Whether parameter [i] followed a colon, so belongs to the one before it. */
    fun isSub(i: Int): Boolean = i < size && subs[i]

    internal fun clear() { size = 0 }
    internal fun startFirst() { if (size == 0) { size = 1; values[0] = -1; subs[0] = false } }
    internal fun digit(d: Int) {
        startFirst()
        val v = values[size - 1]
        values[size - 1] = if (v < 0) d else minOf(v * 10 + d, 99_999)
    }
    internal fun next(sub: Boolean) {
        startFirst()
        if (size < MAX) { values[size] = -1; subs[size] = sub; size++ }
    }

    override fun toString() = (0 until size).joinToString("") { (if (it == 0) "" else if (subs[it]) ":" else ";") + (if (values[it] < 0) "" else values[it].toString()) }

    companion object { const val MAX = 32 }
}

/**
 * The DEC/ANSI escape-sequence parser (Paul Williams' state machine, as used by xterm-compatible
 * terminals), with UTF-8 decoding in front (execution plan 4.6, index SSH-02). Input is the raw byte
 * stream from the server, in pieces of any size: a sequence or a UTF-8 character split across two
 * calls is put back together. Invalid UTF-8 prints U+FFFD. OSC and DCS strings are capped, so a
 * hostile server cannot make the client buffer without limit.
 */
class VtParser(private val handler: VtHandler) {
    private enum class State { GROUND, ESCAPE, ESCAPE_INTERMEDIATE, CSI_ENTRY, CSI_PARAM, CSI_INTERMEDIATE, CSI_IGNORE,
        DCS_ENTRY, DCS_PARAM, DCS_INTERMEDIATE, DCS_PASSTHROUGH, DCS_IGNORE, OSC_STRING, STRING_IGNORE }

    private var state = State.GROUND
    private val params = CsiParams()
    private var prefix = 0.toChar()
    private var intermediates = 0
    private val string = StringBuilder()
    private var stringOverflow = false
    private var dcsFinal = 0.toChar()
    // UTF-8 decoder
    private var utf8Need = 0
    private var utf8Cp = 0
    private var utf8Min = 0

    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        for (i in offset until offset + length) byte(bytes[i].toInt() and 0xFF)
    }

    private fun byte(b: Int) {
        if (utf8Need > 0) {
            if (b and 0xC0 == 0x80) {
                utf8Cp = (utf8Cp shl 6) or (b and 0x3F)
                if (--utf8Need == 0) {
                    val cp = utf8Cp
                    codepoint(if (cp < utf8Min || cp in 0xD800..0xDFFF || cp > 0x10FFFF) REPLACEMENT else cp)
                }
                return
            }
            utf8Need = 0
            codepoint(REPLACEMENT)                         // a sequence cut short; this byte starts afresh
        }
        when {
            b < 0x80 -> codepoint(b)
            b in 0xC2..0xDF -> { utf8Need = 1; utf8Cp = b and 0x1F; utf8Min = 0x80 }
            b in 0xE0..0xEF -> { utf8Need = 2; utf8Cp = b and 0x0F; utf8Min = 0x800 }
            b in 0xF0..0xF4 -> { utf8Need = 3; utf8Cp = b and 0x07; utf8Min = 0x10000 }
            else -> codepoint(REPLACEMENT)
        }
    }

    private fun codepoint(c: Int) {
        // anywhere: CAN and SUB cancel, ESC starts a new sequence (and ends a string)
        when (c) {
            0x18, 0x1A -> { if (state == State.GROUND) handler.execute(c); state = State.GROUND; return }
            0x1B -> {
                when (state) {
                    State.OSC_STRING -> { endOsc(bel = false) }
                    State.DCS_PASSTHROUGH -> endDcs()
                    else -> {}
                }
                enter(State.ESCAPE); return
            }
        }
        when (state) {
            State.GROUND -> when {
                c < 0x20 -> handler.execute(c)
                c == 0x7F || c in 0x80..0x9F -> {}
                else -> handler.print(c)
            }
            State.ESCAPE -> when {
                c < 0x20 -> handler.execute(c)
                c in 0x20..0x2F -> { collect(c); state = State.ESCAPE_INTERMEDIATE }
                c == '['.code -> enter(State.CSI_ENTRY)
                c == ']'.code -> enter(State.OSC_STRING)
                c == 'P'.code -> enter(State.DCS_ENTRY)
                c == 'X'.code || c == '^'.code || c == '_'.code -> state = State.STRING_IGNORE
                c in 0x30..0x7E -> { handler.esc(intermediates, c.toChar()); state = State.GROUND }
                else -> {}
            }
            State.ESCAPE_INTERMEDIATE -> when {
                c < 0x20 -> handler.execute(c)
                c in 0x20..0x2F -> collect(c)
                c in 0x30..0x7E -> { handler.esc(intermediates, c.toChar()); state = State.GROUND }
                else -> {}
            }
            State.CSI_ENTRY, State.CSI_PARAM -> when {
                c < 0x20 -> handler.execute(c)
                c in 0x30..0x39 -> { params.digit(c - 0x30); state = State.CSI_PARAM }
                c == ';'.code || c == ':'.code -> { params.next(sub = c == ':'.code); state = State.CSI_PARAM }
                c in 0x3C..0x3F -> if (state == State.CSI_ENTRY) { prefix = c.toChar(); state = State.CSI_PARAM } else state = State.CSI_IGNORE
                c in 0x20..0x2F -> { collect(c); state = State.CSI_INTERMEDIATE }
                c in 0x40..0x7E -> { handler.csi(params, prefix, intermediates, c.toChar()); state = State.GROUND }
                else -> {}
            }
            State.CSI_INTERMEDIATE -> when {
                c < 0x20 -> handler.execute(c)
                c in 0x20..0x2F -> collect(c)
                c in 0x30..0x3F -> state = State.CSI_IGNORE
                c in 0x40..0x7E -> { handler.csi(params, prefix, intermediates, c.toChar()); state = State.GROUND }
                else -> {}
            }
            State.CSI_IGNORE -> when {
                c < 0x20 -> handler.execute(c)
                c in 0x40..0x7E -> state = State.GROUND
                else -> {}
            }
            State.DCS_ENTRY, State.DCS_PARAM -> when {
                c < 0x20 -> {}
                c in 0x30..0x39 -> { params.digit(c - 0x30); state = State.DCS_PARAM }
                c == ';'.code || c == ':'.code -> { params.next(sub = c == ':'.code); state = State.DCS_PARAM }
                c in 0x3C..0x3F -> if (state == State.DCS_ENTRY) { prefix = c.toChar(); state = State.DCS_PARAM } else state = State.DCS_IGNORE
                c in 0x20..0x2F -> { collect(c); state = State.DCS_INTERMEDIATE }
                c in 0x40..0x7E -> { dcsFinal = c.toChar(); string.clear(); stringOverflow = false; state = State.DCS_PASSTHROUGH }
                else -> {}
            }
            State.DCS_INTERMEDIATE -> when {
                c in 0x20..0x2F -> collect(c)
                c in 0x30..0x3F -> state = State.DCS_IGNORE
                c in 0x40..0x7E -> { dcsFinal = c.toChar(); string.clear(); stringOverflow = false; state = State.DCS_PASSTHROUGH }
                else -> {}
            }
            State.DCS_PASSTHROUGH -> if (c != 0x7F) append(c, MAX_DCS)
            State.DCS_IGNORE, State.STRING_IGNORE -> {}
            State.OSC_STRING -> when {
                c == 0x07 -> { endOsc(bel = true); state = State.GROUND }
                c < 0x20 -> {}
                else -> append(c, MAX_OSC)
            }
        }
    }

    private fun enter(s: State) {
        state = s
        params.clear(); prefix = 0.toChar(); intermediates = 0
        if (s == State.OSC_STRING) { string.clear(); stringOverflow = false }
    }

    private fun collect(c: Int) {
        // two intermediates are enough for every sequence ArcDesk acts on; more are kept as a marker
        intermediates = when {
            intermediates == 0 -> c
            intermediates < 0x100 -> intermediates or (c shl 8)
            else -> intermediates or 0x10000
        }
    }

    private fun append(c: Int, max: Int) {
        if (string.length >= max) { stringOverflow = true; return }
        if (c < 0x10000) string.append(c.toChar()) else {
            val v = c - 0x10000
            string.append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
        }
    }

    private fun endOsc(bel: Boolean) { if (!stringOverflow) handler.osc(string.toString(), bel); string.clear() }
    private fun endDcs() { if (!stringOverflow) handler.dcs(params, prefix, intermediates, dcsFinal, string.toString()); string.clear() }

    companion object {
        const val REPLACEMENT = 0xFFFD
        /** OSC strings longer than this are dropped (OSC 52 clipboard copies are the long ones). */
        const val MAX_OSC = 1 shl 20
        const val MAX_DCS = 1 shl 16
        /** The packed form of intermediate bytes, for comparing with a handler's [intermediates]. */
        fun intermediate(s: String): Int = s.foldIndexed(0) { i, acc, ch -> acc or (ch.code shl (8 * i)) }
    }
}
