package dev.arcdesk.core.vnc

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/** JVM JPEG decoding for Tight (index VNC-11); the Android app supplies a BitmapFactory one. */
object ImageIoJpegDecoder : JpegDecoder {
    override fun decode(data: ByteArray, w: Int, h: Int, out: IntArray) {
        val img = ImageIO.read(ByteArrayInputStream(data)) ?: throw RfbException("not a JPEG image")
        if (img.width != w || img.height != h) throw RfbException("JPEG is ${img.width}x${img.height}, rectangle is ${w}x$h")
        img.getRGB(0, 0, w, h, out, 0, w)
        for (i in 0 until w * h) out[i] = out[i] or (0xFF shl 24)
    }
}
