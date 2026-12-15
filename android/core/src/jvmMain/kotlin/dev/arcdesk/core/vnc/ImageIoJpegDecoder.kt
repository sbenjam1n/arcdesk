package dev.arcdesk.core.vnc

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/** JVM JPEG decoding for Tight (index VNC-11); the Android app supplies a BitmapFactory one. */
object ImageIoJpegDecoder : JpegDecoder {
    override fun decode(data: ByteArray, w: Int, h: Int, out: IntArray) {
        val input = ImageIO.createImageInputStream(ByteArrayInputStream(data))
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull { it.formatName.equals("jpeg", ignoreCase = true) }
            ?: throw RfbException("not a JPEG image")
        try {
            reader.input = input
            // check the size in the header before decoding: the server is untrusted, and a forged
            // header would otherwise make ImageIO allocate whatever size it claims
            val jw = reader.getWidth(0)
            val jh = reader.getHeight(0)
            if (jw != w || jh != h) throw RfbException("JPEG is ${jw}x$jh, rectangle is ${w}x$h")
            val img = reader.read(0)
            img.getRGB(0, 0, w, h, out, 0, w)
        } finally {
            reader.dispose()
            input.close()
        }
        for (i in 0 until w * h) out[i] = out[i] or (0xFF shl 24)
    }
}
