package dev.arcdesk.core.term

import dev.arcdesk.core.vnc.AndroidKeyCode as K

/** Modifier keys held with a key. */
data class Mods(val shift: Boolean = false, val alt: Boolean = false, val ctrl: Boolean = false, val meta: Boolean = false) {
    /** xterm's modifier parameter: 1 plus shift 1, alt 2, ctrl 4, meta 8; 1 means none. */
    val xterm: Int get() = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0) + (if (meta) 8 else 0)
    val any: Boolean get() = shift || alt || ctrl || meta

    companion object { val NONE = Mods() }
}

/**
 * What a key sends to the program in a terminal (execution plan 5.8), as xterm sends it: cursor and
 * editing keys as escape sequences (application cursor and keypad modes respected, modifiers as
 * xterm's `CSI 1;m` form), Ctrl with a character as a control code, Alt as an ESC prefix, and
 * characters in UTF-8. Key codes are Android's (`KeyEvent.KEYCODE_*`, see [K]); [unicodeChar] is the
 * character the key makes with Shift but without Ctrl, Alt or Meta, 0 if none.
 */
object TermKeys {
    private const val ESC = "\u001b"

    fun encode(keyCode: Int, unicodeChar: Int, mods: Mods = Mods.NONE, term: Terminal? = null): ByteArray? =
        encode(keyCode, unicodeChar, mods, term?.applicationCursorKeys ?: false, term?.applicationKeypad ?: false)

    fun encode(keyCode: Int, unicodeChar: Int, mods: Mods, appCursor: Boolean, appKeypad: Boolean): ByteArray? {
        val m = mods.xterm
        fun csi(final: Char) = if (m == 1) "$ESC[$final" else "$ESC[1;$m$final"
        fun cursor(final: Char) = if (m == 1 && appCursor) "${ESC}O$final" else csi(final)
        fun tilde(n: Int) = if (m == 1) "$ESC[$n~" else "$ESC[$n;$m~"
        fun ss3(final: Char) = if (m == 1) "${ESC}O$final" else "$ESC[1;$m$final"
        val s: String? = when (keyCode) {
            K.DPAD_UP -> cursor('A')
            K.DPAD_DOWN -> cursor('B')
            K.DPAD_RIGHT -> cursor('C')
            K.DPAD_LEFT -> cursor('D')
            K.MOVE_HOME -> cursor('H')
            K.MOVE_END -> cursor('F')
            K.INSERT -> tilde(2)
            K.FORWARD_DEL -> tilde(3)
            K.PAGE_UP -> tilde(5)
            K.PAGE_DOWN -> tilde(6)
            in K.F1..K.F1 + 3 -> ss3("PQRS"[keyCode - K.F1])
            in K.F1 + 4..K.F12 -> tilde(intArrayOf(15, 17, 18, 19, 20, 21, 23, 24)[keyCode - K.F1 - 4])
            K.ENTER, K.NUMPAD_ENTER -> if (appKeypad && keyCode == K.NUMPAD_ENTER) "${ESC}OM" else alt(mods, "\r")
            K.TAB -> if (mods.shift) "$ESC[Z" else alt(mods, "\t")
            K.DEL -> alt(mods, if (mods.ctrl) "\u0008" else "\u007f")    // Backspace
            K.ESCAPE -> alt(mods, ESC)
            else -> null
        }
        if (s != null) return s.encodeToByteArray()
        if (appKeypad && !mods.any) keypad(keyCode)?.let { return it.encodeToByteArray() }
        if (unicodeChar == 0) return null
        if (mods.ctrl) control(unicodeChar)?.let { return alt(mods, it.toString()).encodeToByteArray() }
        return alt(mods, TermLine.codePointToString(unicodeChar)).encodeToByteArray()
    }

    /** Text typed or pasted as one piece (a phone's keyboard, the clipboard), bracketed if the program asked. */
    fun text(text: String, term: Terminal? = null, paste: Boolean = false): ByteArray {
        val t = text.replace("\r\n", "\r").replace('\n', '\r')
        return (if (paste && term?.bracketedPaste == true) "$ESC[200~$t$ESC[201~" else t).encodeToByteArray()
    }

    /**
     * A wheel notch at cell ([col], [row]), 0-based. With mouse tracking on, a wheel event in the
     * terminal's mouse encoding; otherwise null (the caller scrolls its own scrollback, or on the
     * alternate screen sends [alternateScroll]'s arrow keys as xterm does).
     */
    fun wheel(up: Boolean, col: Int, row: Int, term: Terminal): ByteArray? {
        if (term.mouseTracking == MouseTracking.NONE) return null
        val b = if (up) 64 else 65
        val x = col + 1
        val y = row + 1
        val s = when (term.mouseEncoding) {
            MouseEncoding.SGR -> "$ESC[<$b;$x;${y}M"
            MouseEncoding.URXVT -> "$ESC[${b + 32};$x;${y}M"
            else -> if (x > 223 || y > 223) return null else "$ESC[M" + (32 + b).toChar() + (32 + x).toChar() + (32 + y).toChar()
        }
        return if (term.mouseEncoding == MouseEncoding.DEFAULT) s.map { it.code.toByte() }.toByteArray() else s.encodeToByteArray()
    }

    /** Three arrow keys a notch, for programs on the alternate screen without mouse tracking (less, man). */
    fun alternateScroll(up: Boolean, term: Terminal): ByteArray =
        (encode(if (up) K.DPAD_UP else K.DPAD_DOWN, 0, Mods.NONE, term)!!.decodeToString().repeat(3)).encodeToByteArray()

    private fun alt(mods: Mods, s: String) = if (mods.alt || mods.meta) ESC + s else s

    /** Ctrl with a character: the C0 control code xterm sends, or null if there is none. */
    fun control(c: Int): Char? = when (c) {
        in 'a'.code..'z'.code -> (c - 'a'.code + 1).toChar()
        in 'A'.code..'Z'.code -> (c - 'A'.code + 1).toChar()
        '@'.code, ' '.code, '2'.code -> '\u0000'
        '['.code, '3'.code -> '\u001b'
        '\\'.code, '4'.code -> '\u001c'
        ']'.code, '5'.code -> '\u001d'
        '^'.code, '6'.code -> '\u001e'
        '_'.code, '-'.code, '7'.code -> '\u001f'
        '?'.code, '8'.code -> '\u007f'
        else -> null
    }

    private fun keypad(keyCode: Int): String? = when (keyCode) {
        in K.NUMPAD_0..K.NUMPAD_9 -> "${ESC}O" + ('p' + (keyCode - K.NUMPAD_0))
        K.NUMPAD_MULTIPLY -> "${ESC}Oj"
        K.NUMPAD_ADD -> "${ESC}Ok"
        K.NUMPAD_COMMA -> "${ESC}Ol"
        K.NUMPAD_SUBTRACT -> "${ESC}Om"
        K.NUMPAD_DOT -> "${ESC}On"
        K.NUMPAD_DIVIDE -> "${ESC}Oo"
        K.NUMPAD_EQUALS -> "${ESC}OX"
        else -> null
    }
}
