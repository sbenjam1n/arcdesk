// Rectangle decoders for the lossless encodings (index VNC-10). All assume the pixel format ArcDesk
// requests (PixelFormat.ARGB32: 32-bit little-endian 0x00RRGGBB), so a pixel is 4 bytes B, G, R, X,
// and a compact "CPIXEL" (TRLE, ZRLE) is 3 bytes B, G, R. Every rectangle and sub-rectangle is
// checked against its bounds before anything is written.
package dev.arcdesk.core.vnc

internal fun argb4(b: ByteArray, o: Int): Int =
    (0xFF shl 24) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 1].toInt() and 0xFF) shl 8) or (b[o].toInt() and 0xFF)

internal fun argb3(b: ByteArray, o: Int): Int = argb4(b, o)

internal fun ByteInput.pixel4(tmp: ByteArray): Int { readFully(tmp, 0, 4); return argb4(tmp, 0) }
internal fun ByteInput.pixel3(tmp: ByteArray): Int { readFully(tmp, 0, 3); return argb3(tmp, 0) }

object RawDecoder {
    fun decode(r: ByteInput, fb: Framebuffer, rect: Rect) {
        fb.requireInside(rect)
        val row = ByteArray(rect.w * 4)
        for (y in rect.y until rect.bottom) {
            r.readFully(row, 0, row.size)
            val base = y * fb.width + rect.x
            for (i in 0 until rect.w) fb.pixels[base + i] = argb4(row, i * 4)
        }
    }
}

object CopyRectDecoder {
    fun decode(r: RfbReader, fb: Framebuffer, rect: Rect) {
        val sx = r.u16()
        val sy = r.u16()
        fb.requireInside(rect)
        fb.copy(sx, sy, rect)
    }
}

/** Hextile (5): 16×16 tiles, each raw or a background plus sub-rectangles. */
object HextileDecoder {
    private const val RAW = 1
    private const val BACKGROUND = 2
    private const val FOREGROUND = 4
    private const val ANY_SUBRECTS = 8
    private const val SUBRECTS_COLOURED = 16

    fun decode(r: ByteInput, fb: Framebuffer, rect: Rect) {
        fb.requireInside(rect)
        val tmp = ByteArray(4)
        var bg = 0
        var fg = 0
        var haveBg = false
        var ty = rect.y
        while (ty < rect.bottom) {
            val th = minOf(16, rect.bottom - ty)
            var tx = rect.x
            while (tx < rect.right) {
                val tw = minOf(16, rect.right - tx)
                val tile = Rect(tx, ty, tw, th)
                val mask = r.u8()
                if (mask and RAW != 0) {
                    RawDecoder.decode(r, fb, tile)
                } else {
                    if (mask and BACKGROUND != 0) { bg = r.pixel4(tmp); haveBg = true }
                    if (!haveBg) throw RfbException("Hextile tile without a background colour")
                    if (mask and FOREGROUND != 0) fg = r.pixel4(tmp)
                    fb.fill(tile, bg)
                    if (mask and ANY_SUBRECTS != 0) {
                        val n = r.u8()
                        val coloured = mask and SUBRECTS_COLOURED != 0
                        repeat(n) {
                            val c = if (coloured) r.pixel4(tmp) else fg
                            val xy = r.u8()
                            val wh = r.u8()
                            val sx = xy ushr 4
                            val sy = xy and 15
                            val sw = (wh ushr 4) + 1
                            val sh = (wh and 15) + 1
                            if (sx + sw > tw || sy + sh > th) throw RfbException("Hextile sub-rectangle outside its tile")
                            fb.fill(Rect(tx + sx, ty + sy, sw, sh), c)
                        }
                    }
                }
                tx += 16
            }
            ty += 16
        }
    }
}

/**
 * The tile format shared by TRLE (15; 16×16 tiles, read straight from the socket) and ZRLE (16;
 * 64×64 tiles inside one zlib stream). Sub-encodings: 0 raw, 1 solid, 2–16 packed palette,
 * 128 plain RLE, 130–255 palette RLE; TRLE also allows 127 and 129 (reuse the previous palette).
 */
class TileRleDecoder(private val tileSize: Int, private val allowPaletteReuse: Boolean) {
    private val palette = IntArray(127)
    private var paletteSize = 0
    private val tmp = ByteArray(4)
    private var tileBuf = IntArray(tileSize * tileSize)

    fun decode(r: ByteInput, fb: Framebuffer, rect: Rect) {
        fb.requireInside(rect)
        paletteSize = 0
        var ty = rect.y
        while (ty < rect.bottom) {
            val th = minOf(tileSize, rect.bottom - ty)
            var tx = rect.x
            while (tx < rect.right) {
                val tw = minOf(tileSize, rect.right - tx)
                tile(r, fb, Rect(tx, ty, tw, th))
                tx += tileSize
            }
            ty += tileSize
        }
    }

    private fun tile(r: ByteInput, fb: Framebuffer, t: Rect) {
        val sub = r.u8()
        val n = t.w * t.h
        when {
            sub == 0 -> { for (i in 0 until n) tileBuf[i] = r.pixel3(tmp); blit(fb, t) }
            sub == 1 -> fb.fill(t, r.pixel3(tmp))
            sub in 2..16 -> { readPalette(r, sub); packed(r, fb, t) }
            sub == 127 -> { needPalette(); packed(r, fb, t) }
            sub == 128 -> {
                var i = 0
                while (i < n) {
                    val c = r.pixel3(tmp)
                    val len = runLength(r)
                    if (len > n - i) throw RfbException("RLE run past the end of the tile")
                    tileBuf.fill(c, i, i + len); i += len
                }
                blit(fb, t)
            }
            sub == 129 -> { needPalette(); paletteRle(r, fb, t) }
            sub >= 130 -> { readPalette(r, sub - 128); paletteRle(r, fb, t) }
            else -> throw RfbException("unknown tile sub-encoding $sub")
        }
    }

    private fun needPalette() {
        if (!allowPaletteReuse) throw RfbException("palette reuse is not allowed in ZRLE")
        if (paletteSize == 0) throw RfbException("palette reuse with no previous palette")
    }

    private fun readPalette(r: ByteInput, size: Int) {
        for (i in 0 until size) palette[i] = r.pixel3(tmp)
        paletteSize = size
    }

    private fun packed(r: ByteInput, fb: Framebuffer, t: Rect) {
        val bits = when { paletteSize <= 2 -> 1; paletteSize <= 4 -> 2; else -> 4 }
        val rowBytes = (t.w * bits + 7) / 8
        val row = ByteArray(rowBytes)
        val mask = (1 shl bits) - 1
        for (y in 0 until t.h) {
            r.readFully(row, 0, rowBytes)
            for (x in 0 until t.w) {
                val bit = x * bits
                val idx = ((row[bit / 8].toInt() and 0xFF) ushr (8 - bits - bit % 8)) and mask
                if (idx >= paletteSize) throw RfbException("palette index $idx out of range")
                tileBuf[y * t.w + x] = palette[idx]
            }
        }
        blit(fb, t)
    }

    private fun paletteRle(r: ByteInput, fb: Framebuffer, t: Rect) {
        val n = t.w * t.h
        var i = 0
        while (i < n) {
            val b = r.u8()
            val idx = b and 0x7F
            if (idx >= paletteSize) throw RfbException("palette index $idx out of range")
            val len = if (b and 0x80 != 0) runLength(r) else 1
            if (len > n - i) throw RfbException("RLE run past the end of the tile")
            tileBuf.fill(palette[idx], i, i + len); i += len
        }
        blit(fb, t)
    }

    private fun runLength(r: ByteInput): Int {
        var len = 1
        while (true) {
            val b = r.u8()
            len += b
            if (len > tileSize * tileSize) throw RfbException("RLE run longer than a tile")
            if (b != 255) return len
        }
    }

    private fun blit(fb: Framebuffer, t: Rect) {
        for (y in 0 until t.h) tileBuf.copyInto(fb.pixels, (t.y + y) * fb.width + t.x, y * t.w, y * t.w + t.w)
    }
}

/** Cursor pseudo-encoding (-239): pixels then a 1-bit transparency mask, rows padded to bytes. */
object CursorDecoder {
    private const val MAX = 512

    private fun checkSize(w: Int, h: Int) { if (w > MAX || h > MAX) throw RfbException("cursor ${w}x$h is too large") }

    private fun bit(bits: ByteArray, rowBytes: Int, x: Int, y: Int) = (bits[y * rowBytes + x / 8].toInt() ushr (7 - x % 8)) and 1 == 1

    /** Cursor (-239): pixels in the client's format, then a 1-bit mask (rows padded to bytes, MSB leftmost). */
    fun decode(r: ByteInput, hotX: Int, hotY: Int, w: Int, h: Int): CursorShape? {
        checkSize(w, h)
        val px = ByteArray(w * h * 4).also { r.readFully(it, 0, it.size) }
        val rowBytes = (w + 7) / 8
        val mask = ByteArray(rowBytes * h).also { r.readFully(it, 0, it.size) }
        if (w == 0 || h == 0) return null
        val argb = IntArray(w * h) { i -> if (bit(mask, rowBytes, i % w, i / w)) argb4(px, i * 4) else 0 }
        return CursorShape(w, h, hotX.coerceIn(0, w - 1), hotY.coerceIn(0, h - 1), argb)
    }

    /**
     * XCursor (-240): two RGB colours, a bitmap (1 = primary colour, 0 = secondary) and a mask, both
     * 1 bit per pixel with rows padded to bytes. No data at all when the cursor is empty.
     */
    fun decodeX(r: ByteInput, hotX: Int, hotY: Int, w: Int, h: Int): CursorShape? {
        checkSize(w, h)
        if (w == 0 || h == 0) return null
        val rgb = ByteArray(6).also { r.readFully(it) }
        val primary = (0xFF shl 24) or ((rgb[0].toInt() and 0xFF) shl 16) or ((rgb[1].toInt() and 0xFF) shl 8) or (rgb[2].toInt() and 0xFF)
        val secondary = (0xFF shl 24) or ((rgb[3].toInt() and 0xFF) shl 16) or ((rgb[4].toInt() and 0xFF) shl 8) or (rgb[5].toInt() and 0xFF)
        val rowBytes = (w + 7) / 8
        val bitmap = ByteArray(rowBytes * h).also { r.readFully(it) }
        val mask = ByteArray(rowBytes * h).also { r.readFully(it) }
        val argb = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (!bit(mask, rowBytes, x, y)) 0 else if (bit(bitmap, rowBytes, x, y)) primary else secondary
        }
        return CursorShape(w, h, hotX.coerceIn(0, w - 1), hotY.coerceIn(0, h - 1), argb)
    }

    /**
     * Cursor With Alpha (-314): an encoding, then the pixels in it as R, G, B, A with pre-multiplied
     * alpha. Only Raw is accepted (TigerVNC sends Raw; other encodings would need RGBA decoders).
     * Returned with straight alpha, like the other cursor shapes.
     */
    fun decodeAlpha(r: ByteInput, hotX: Int, hotY: Int, w: Int, h: Int): CursorShape? {
        checkSize(w, h)
        val enc = ((r.u8() shl 24) or (r.u8() shl 16) or (r.u8() shl 8) or r.u8())
        if (enc != Encoding.RAW) throw RfbException("cursor with alpha in ${Encoding.name(enc)} is not supported")
        val px = ByteArray(w * h * 4).also { r.readFully(it, 0, it.size) }
        if (w == 0 || h == 0) return null
        val argb = IntArray(w * h) { i ->
            val a = px[i * 4 + 3].toInt() and 0xFF
            if (a == 0) 0 else {
                fun straight(c: Int) = minOf(255, ((c and 0xFF) * 255 + a / 2) / a)
                (a shl 24) or (straight(px[i * 4].toInt()) shl 16) or (straight(px[i * 4 + 1].toInt()) shl 8) or straight(px[i * 4 + 2].toInt())
            }
        }
        return CursorShape(w, h, hotX.coerceIn(0, w - 1), hotY.coerceIn(0, h - 1), argb)
    }
}
