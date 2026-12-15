package dev.arcdesk.core.vnc

/**
 * Android key codes (`android.view.KeyEvent.KEYCODE_*`) that need a table entry. Kept here so the
 * mapping is testable on the JVM; `KeysymsTest` checks every value against the SDK's android.jar.
 */
object AndroidKeyCode {
    const val STAR = 17; const val POUND = 18
    const val DPAD_UP = 19; const val DPAD_DOWN = 20; const val DPAD_LEFT = 21; const val DPAD_RIGHT = 22
    const val A = 29; const val Z = 54; const val NUM_0 = 7; const val NUM_9 = 16
    const val COMMA = 55; const val PERIOD = 56
    const val ALT_LEFT = 57; const val ALT_RIGHT = 58; const val SHIFT_LEFT = 59; const val SHIFT_RIGHT = 60
    const val TAB = 61; const val SPACE = 62; const val ENTER = 66; const val DEL = 67
    const val GRAVE = 68; const val MINUS = 69; const val EQUALS = 70; const val LEFT_BRACKET = 71
    const val RIGHT_BRACKET = 72; const val BACKSLASH = 73; const val SEMICOLON = 74; const val APOSTROPHE = 75
    const val SLASH = 76; const val AT = 77; const val PLUS = 81; const val MENU = 82
    const val PAGE_UP = 92; const val PAGE_DOWN = 93; const val ESCAPE = 111; const val FORWARD_DEL = 112
    const val CTRL_LEFT = 113; const val CTRL_RIGHT = 114; const val CAPS_LOCK = 115; const val SCROLL_LOCK = 116
    const val META_LEFT = 117; const val META_RIGHT = 118; const val SYSRQ = 120; const val BREAK = 121
    const val MOVE_HOME = 122; const val MOVE_END = 123; const val INSERT = 124
    const val F1 = 131; const val F12 = 142; const val NUM_LOCK = 143
    const val NUMPAD_0 = 144; const val NUMPAD_9 = 153; const val NUMPAD_DIVIDE = 154; const val NUMPAD_MULTIPLY = 155
    const val NUMPAD_SUBTRACT = 156; const val NUMPAD_ADD = 157; const val NUMPAD_DOT = 158; const val NUMPAD_COMMA = 159
    const val NUMPAD_ENTER = 160; const val NUMPAD_EQUALS = 161
}

/** X11 keysyms, which RFB KeyEvent messages carry (RFC 6143 §7.5.4), and the mapping from Android keys and text. */
object Keysym {
    const val BACKSPACE = 0xFF08L; const val TAB = 0xFF09L; const val RETURN = 0xFF0DL; const val PAUSE = 0xFF13L
    const val SCROLL_LOCK = 0xFF14L; const val ESCAPE = 0xFF1BL; const val HOME = 0xFF50L; const val LEFT = 0xFF51L
    const val UP = 0xFF52L; const val RIGHT = 0xFF53L; const val DOWN = 0xFF54L; const val PAGE_UP = 0xFF55L
    const val PAGE_DOWN = 0xFF56L; const val END = 0xFF57L; const val PRINT = 0xFF61L; const val INSERT = 0xFF63L
    const val MENU = 0xFF67L; const val NUM_LOCK = 0xFF7FL; const val KP_ENTER = 0xFF8DL; const val KP_HOME = 0xFF95L
    const val KP_LEFT = 0xFF96L; const val KP_UP = 0xFF97L; const val KP_RIGHT = 0xFF98L; const val KP_DOWN = 0xFF99L
    const val KP_PAGE_UP = 0xFF9AL; const val KP_PAGE_DOWN = 0xFF9BL; const val KP_END = 0xFF9CL; const val KP_BEGIN = 0xFF9DL
    const val KP_INSERT = 0xFF9EL; const val KP_DELETE = 0xFF9FL; const val KP_MULTIPLY = 0xFFAAL; const val KP_ADD = 0xFFABL
    const val KP_SEPARATOR = 0xFFACL; const val KP_SUBTRACT = 0xFFADL; const val KP_DECIMAL = 0xFFAEL; const val KP_DIVIDE = 0xFFAFL
    const val KP_0 = 0xFFB0L; const val KP_EQUAL = 0xFFBDL; const val F1 = 0xFFBEL
    const val SHIFT_L = 0xFFE1L; const val SHIFT_R = 0xFFE2L; const val CONTROL_L = 0xFFE3L; const val CONTROL_R = 0xFFE4L
    const val CAPS_LOCK = 0xFFE5L; const val ALT_L = 0xFFE9L; const val ALT_R = 0xFFEAL; const val SUPER_L = 0xFFEBL
    const val SUPER_R = 0xFFECL; const val DELETE = 0xFFFFL
    /** Keysyms for Unicode characters outside Latin-1 are 0x01000000 + code point (X11 convention). */
    const val UNICODE_BASE = 0x01000000L

    /** Keys whose keysym does not depend on the character they produce. */
    private val special: Map<Int, Long> = buildMap {
        put(AndroidKeyCode.DPAD_UP, UP); put(AndroidKeyCode.DPAD_DOWN, DOWN)
        put(AndroidKeyCode.DPAD_LEFT, LEFT); put(AndroidKeyCode.DPAD_RIGHT, RIGHT)
        put(AndroidKeyCode.ALT_LEFT, ALT_L); put(AndroidKeyCode.ALT_RIGHT, ALT_R)
        put(AndroidKeyCode.SHIFT_LEFT, SHIFT_L); put(AndroidKeyCode.SHIFT_RIGHT, SHIFT_R)
        put(AndroidKeyCode.CTRL_LEFT, CONTROL_L); put(AndroidKeyCode.CTRL_RIGHT, CONTROL_R)
        put(AndroidKeyCode.META_LEFT, SUPER_L); put(AndroidKeyCode.META_RIGHT, SUPER_R)
        put(AndroidKeyCode.TAB, TAB); put(AndroidKeyCode.ENTER, RETURN); put(AndroidKeyCode.DEL, BACKSPACE)
        put(AndroidKeyCode.FORWARD_DEL, DELETE); put(AndroidKeyCode.ESCAPE, ESCAPE); put(AndroidKeyCode.MENU, MENU)
        put(AndroidKeyCode.PAGE_UP, PAGE_UP); put(AndroidKeyCode.PAGE_DOWN, PAGE_DOWN)
        put(AndroidKeyCode.MOVE_HOME, HOME); put(AndroidKeyCode.MOVE_END, END); put(AndroidKeyCode.INSERT, INSERT)
        put(AndroidKeyCode.CAPS_LOCK, CAPS_LOCK); put(AndroidKeyCode.NUM_LOCK, NUM_LOCK)
        put(AndroidKeyCode.SCROLL_LOCK, SCROLL_LOCK); put(AndroidKeyCode.SYSRQ, PRINT); put(AndroidKeyCode.BREAK, PAUSE)
        for (i in 0..11) put(AndroidKeyCode.F1 + i, F1 + i)
        put(AndroidKeyCode.NUMPAD_DIVIDE, KP_DIVIDE); put(AndroidKeyCode.NUMPAD_MULTIPLY, KP_MULTIPLY)
        put(AndroidKeyCode.NUMPAD_SUBTRACT, KP_SUBTRACT); put(AndroidKeyCode.NUMPAD_ADD, KP_ADD)
        put(AndroidKeyCode.NUMPAD_COMMA, KP_SEPARATOR); put(AndroidKeyCode.NUMPAD_ENTER, KP_ENTER)
        put(AndroidKeyCode.NUMPAD_EQUALS, KP_EQUAL)
    }

    /** Numpad 0–9 with Num Lock off act as navigation keys (KP_Insert, KP_End, KP_Down, ...). */
    private val numpadNavigation = longArrayOf(KP_INSERT, KP_END, KP_DOWN, KP_PAGE_DOWN, KP_LEFT, KP_BEGIN, KP_RIGHT, KP_HOME, KP_UP, KP_PAGE_UP)

    /** Base characters of printable keys, for when Android reports no character (for example with Ctrl held). */
    private val baseChar: Map<Int, Char> = buildMap {
        for (i in 0..25) put(AndroidKeyCode.A + i, 'a' + i)
        for (i in 0..9) put(AndroidKeyCode.NUM_0 + i, '0' + i)
        put(AndroidKeyCode.SPACE, ' '); put(AndroidKeyCode.GRAVE, '`'); put(AndroidKeyCode.MINUS, '-')
        put(AndroidKeyCode.EQUALS, '='); put(AndroidKeyCode.LEFT_BRACKET, '['); put(AndroidKeyCode.RIGHT_BRACKET, ']')
        put(AndroidKeyCode.BACKSLASH, '\\'); put(AndroidKeyCode.SEMICOLON, ';'); put(AndroidKeyCode.APOSTROPHE, '\'')
        put(AndroidKeyCode.SLASH, '/'); put(AndroidKeyCode.COMMA, ','); put(AndroidKeyCode.PERIOD, '.')
        put(AndroidKeyCode.AT, '@'); put(AndroidKeyCode.PLUS, '+'); put(AndroidKeyCode.POUND, '#'); put(AndroidKeyCode.STAR, '*')
    }

    /**
     * The keysym for one character, or null if it has none (C0/C1 controls other than the editing ones,
     * surrogates). Latin-1 maps directly; other Unicode uses [UNICODE_BASE].
     */
    fun forChar(codePoint: Int): Long? = when (codePoint) {
        '\n'.code, '\r'.code -> RETURN
        '\t'.code -> TAB
        '\b'.code -> BACKSPACE
        0x1B -> ESCAPE
        0x7F -> DELETE
        in 0x20..0x7E, in 0xA0..0xFF -> codePoint.toLong()
        in 0x100..0xD7FF, in 0xE000..0x10FFFF -> UNICODE_BASE + codePoint
        else -> null
    }

    private const val US_SHIFTED = "~!@#$%^&*()_+{}|:\"<>?"

    /**
     * True for keysyms a US keyboard types with Shift: A–Z and the shifted ASCII symbols. Used to send
     * Shift around typed text, because some servers (x0vncserver 1.12) do not add it themselves and
     * drop characters; servers that do (Xvnc, x11vnc) accept it either way.
     */
    fun shiftedOnUsLayout(sym: Long): Boolean =
        sym in 0x41L..0x5AL || (sym in 0x21L..0x7EL && sym.toInt().toChar() in US_SHIFTED)

    /** Keysyms for a run of text (an IME commit or typed paste), one per code point; unmappable ones are dropped. */
    fun forText(text: String): List<Long> {
        val out = ArrayList<Long>(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val cp = if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                i++; ((c.code - 0xD800) shl 10) + (text[i].code - 0xDC00) + 0x10000
            } else c.code
            forChar(cp)?.let(out::add)
            i++
        }
        return out
    }

    /**
     * The keysym for an Android key event. [unicodeChar] is `KeyEvent.getUnicodeChar(metaState)` with the
     * Ctrl, Alt and Meta bits removed from the meta state (0 if the key makes no character). Modifier keys
     * map to their own keysyms; the app sends them as separate key events, as VNC servers expect.
     * Returns null for keys with no VNC meaning (volume, media and so on).
     */
    fun fromAndroid(keyCode: Int, unicodeChar: Int = 0): Long? {
        if (keyCode in AndroidKeyCode.NUMPAD_0..AndroidKeyCode.NUMPAD_9) {
            val n = keyCode - AndroidKeyCode.NUMPAD_0
            return if (unicodeChar != 0) KP_0 + n else numpadNavigation[n]
        }
        if (keyCode == AndroidKeyCode.NUMPAD_DOT) return if (unicodeChar != 0) KP_DECIMAL else KP_DELETE
        special[keyCode]?.let { return it }
        if (unicodeChar != 0) return forChar(unicodeChar)
        return baseChar[keyCode]?.let { it.code.toLong() }
    }
}

/**
 * XT scancodes ("qnum", as QEMU extended key events carry them) from Linux evdev key codes, which is
 * what Android reports for hardware keyboards (`KeyEvent.getScanCode()`). Codes 1 to 83 are the same
 * in both; 0xE0-prefixed keys are encoded as 0x80 | second byte. Print Screen is 0x54 and Pause
 * 0xC6, as the spec asks. Checked against TigerVNC's own reverse table in the Docker tests.
 */
object XtScancode {
    private val extra: Map<Int, Int> = mapOf(
        85 to 0x76,   // KEY_ZENKAKUHANKAKU
        86 to 0x56,   // KEY_102ND (the extra key left of Z on ISO keyboards)
        87 to 0x57, 88 to 0x58,                                   // F11, F12
        89 to 0x73, 90 to 0x78, 91 to 0x77, 92 to 0x79, 93 to 0x70, 94 to 0x7b, 95 to 0x5c,   // Japanese keys
        96 to 0x9c,   // KP Enter
        97 to 0x9d,   // Right Ctrl
        98 to 0xb5,   // KP /
        99 to 0x54,   // SysRq / Print Screen
        100 to 0xb8,  // Right Alt (AltGr)
        102 to 0xc7, 103 to 0xc8, 104 to 0xc9, 105 to 0xcb, 106 to 0xcd, 107 to 0xcf, 108 to 0xd0, 109 to 0xd1,   // Home, arrows, PgUp/Dn, End
        110 to 0xd2, 111 to 0xd3,                                 // Insert, Delete
        113 to 0xa0, 114 to 0xae, 115 to 0xb0,                    // Mute, Volume down, Volume up
        116 to 0xde,  // Power
        117 to 0x59,  // KP =
        119 to 0xc6,  // Pause
        121 to 0x7e,  // KP ,
        122 to 0x72, 123 to 0x71,                                 // Hangeul, Hanja
        124 to 0x7d,  // Yen
        125 to 0xdb, 126 to 0xdc,                                 // Left and right Meta (Windows/Command)
        127 to 0xdd,  // Compose (Menu)
        163 to 0x99, 164 to 0xa2, 165 to 0x90, 166 to 0xa4,       // Next, Play/Pause, Previous, Stop
        183 to 0x5d, 184 to 0x5e, 185 to 0x5f, 186 to 0x55, 187 to 0x83, 188 to 0xf7,   // F13 to F18
        189 to 0x84, 190 to 0x5a, 191 to 0x74, 192 to 0xf9, 193 to 0x6d, 194 to 0x6f,   // F19 to F24
    )

    /** The XT scancode for an evdev key code, or 0 if unknown (then send a plain key event). */
    fun fromEvdev(code: Int): Int = when (code) {
        in 1..83 -> code
        else -> extra[code] ?: 0
    }

    /** Every evdev code this table knows, for tests. */
    val knownEvdev: List<Int> get() = (1..83).toList() + extra.keys.sorted()
}
