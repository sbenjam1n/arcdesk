package dev.arcdesk.core.vnc

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * Tight JPEG rectangles (index VNC-11) on Android: BitmapFactory, which is libjpeg-turbo through
 * Skia. The size in the JPEG header is checked before any pixels are decoded, because the server is
 * untrusted and a forged header would otherwise allocate whatever size it claims.
 */
object AndroidJpegDecoder : JpegDecoder {
    override fun decode(data: ByteArray, w: Int, h: Int, out: IntArray) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth != w || bounds.outHeight != h) {
            throw RfbException(if (bounds.outWidth <= 0) "not a JPEG image" else "JPEG is ${bounds.outWidth}x${bounds.outHeight}, rectangle is ${w}x$h")
        }
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: throw RfbException("corrupt JPEG data")
        try {
            if (bmp.width != w || bmp.height != h) throw RfbException("JPEG decoded to ${bmp.width}x${bmp.height}, rectangle is ${w}x$h")
            bmp.getPixels(out, 0, w, 0, 0, w, h)
        } finally {
            bmp.recycle()
        }
    }
}
