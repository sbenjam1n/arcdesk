package dev.arcdesk.core.vnc

import java.util.zip.DataFormatException
import java.util.zip.Inflater

actual class ZStream actual constructor() {
    private val inf = Inflater()
    private var input = ByteArray(0)

    actual fun feed(data: ByteArray) {
        val left = inf.remaining
        input = if (left > 0) input.copyOfRange(input.size - left, input.size) + data else data
        inf.setInput(input)
    }

    actual fun inflate(out: ByteArray, off: Int, len: Int): Int = try {
        inf.inflate(out, off, len)
    } catch (e: DataFormatException) {
        throw RfbException("corrupt zlib data: ${e.message}")
    }

    actual fun close() = inf.end()
}
