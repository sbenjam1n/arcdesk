// Extended clipboard (pseudo-encoding 0xC0A1E5CE, index VNC-26): ServerCutText and ClientCutText with
// a negative length carry a flags word (formats in bits 0-15, actions in bits 24-28) and, for
// "provide", a zlib stream of (size, data) per format. ArcDesk handles text only: UTF-8 with CR LF
// line ends and a terminating NUL on the wire, plain Kotlin strings with LF in the API.
package dev.arcdesk.core.vnc

object ExtendedClipboard {
    const val TEXT = 1L
    const val RTF = 1L shl 1
    const val HTML = 1L shl 2
    const val DIB = 1L shl 3
    const val FILES = 1L shl 4
    const val FORMATS = 0xFFFFL
    const val CAPS = 1L shl 24
    const val REQUEST = 1L shl 25
    const val PEEK = 1L shl 26
    const val NOTIFY = 1L shl 27
    const val PROVIDE = 1L shl 28

    /**
     * ArcDesk's capabilities: text, every action, and a maximum unsolicited size of 0, so the server
     * announces changes (notify) and the client asks for the text (the spec's recommendation).
     */
    fun capsMessage(): ByteArray = message(CAPS or TEXT or REQUEST or PEEK or NOTIFY or PROVIDE, RfbWriter().s32(0).toByteArray())

    /** A notify, request or peek message (no data). */
    fun actionMessage(flags: Long): ByteArray = message(flags, ByteArray(0))

    /** A provide message with [text], or with no formats when there is none. */
    fun provideMessage(text: String?): ByteArray {
        if (text == null) return message(PROVIDE, zlibStored(ByteArray(0)))
        val utf8 = wireText(text)
        return message(PROVIDE or TEXT, zlibStored(RfbWriter().s32(utf8.size).bytes(utf8).toByteArray()))
    }

    /** Text as the extended clipboard carries it: UTF-8, CR LF line ends, a terminating NUL. */
    fun wireText(text: String): ByteArray = (text.replace("\r\n", "\n").replace("\n", "\r\n") + "\u0000").encodeToByteArray()

    private fun message(flags: Long, body: ByteArray): ByteArray =
        RfbWriter().u8(6).pad(3).s32(-(4 + body.size)).s32(flags.toInt()).bytes(body).toByteArray()

    /**
     * The text in a provide payload ([data] is what follows the flags), or null if it has none.
     * Each message is its own zlib stream. The decompressed size is capped at [maxBytes].
     */
    fun readProvide(flags: Long, data: ByteArray, maxBytes: Int): String? {
        if (flags and TEXT == 0L) return null                  // text is format bit 0, so it comes first
        val z = ZStream()
        try {
            z.feed(data)
            val inp = InflateInput(z, 1 shl 14)
            val size = ((inp.u8().toLong() shl 24) or (inp.u8().toLong() shl 16) or (inp.u8().toLong() shl 8) or inp.u8().toLong())
            if (size > maxBytes) throw RfbException("clipboard text of $size bytes is too large")
            return textFromWire(ByteArray(size.toInt()).also { inp.readFully(it) })
        } finally {
            z.close()
        }
    }

    fun textFromWire(b: ByteArray): String {
        var end = b.size
        while (end > 0 && b[end - 1].toInt() == 0) end--
        return b.decodeToString(0, end).replace("\r\n", "\n")
    }

    /** Number of format bits set (the length of a caps message's size array). */
    fun formatCount(flags: Long): Int = (0 until 16).count { flags and (1L shl it) != 0L }

    /**
     * A zlib stream of stored (uncompressed) deflate blocks, ended with a final block and the
     * Adler-32 checksum. Clipboard text is small, and this needs no compressor on any platform.
     */
    internal fun zlibStored(data: ByteArray): ByteArray {
        val w = RfbWriter().u8(0x78).u8(0x01)
        var off = 0
        do {
            val n = minOf(65535, data.size - off)
            val last = off + n == data.size
            w.u8(if (last) 1 else 0).u8(n and 0xFF).u8(n ushr 8).u8(n.inv() and 0xFF).u8((n.inv() ushr 8) and 0xFF)
            w.bytes(data.copyOfRange(off, off + n))
            off += n
        } while (off < data.size)
        var a = 1L
        var b = 0L
        for (x in data) { a = (a + (x.toInt() and 0xFF)) % 65521; b = (b + a) % 65521 }
        return w.s32(((b shl 16) or a).toInt()).toByteArray()
    }
}
