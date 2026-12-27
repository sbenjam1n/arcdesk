package dev.arcdesk.core

import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The built-in test pattern: a port of `arcdesk/capture/testpattern.py` that gives the same bytes
 * (sharpness gratings, grid, colour bars, circles, labels, and the moving marker). Being identical
 * lets the Android renderer be compared with the desktop one frame for frame (execution plan 5.2).
 * Pixels are RGBA, top row first, as numpy lays them out.
 */
object TestPattern {
    /** 5×7 bitmap glyphs, row by row (no font dependency). */
    private val GLYPHS = mapOf(
        'A' to "01110100011000111111100011000110001", 'R' to "11110100011000111110101001001010001",
        'C' to "01110100011000010000100001000101110", 'D' to "11110100011000110001100011000111110",
        'E' to "11111100001000011110100001000011111", 'S' to "01111100001000001110000010000111110",
        'K' to "10001100101010011000101001001010001", 'T' to "11111001000010000100001000010000100",
        '0' to "01110100011001110101110011000101110", '1' to "00100011000010000100001000010001110",
        '2' to "01110100010000100010001000100011111", '3' to "11110000010000101110000010000111110",
        '4' to "00010001100101010010111110001000010", '5' to "11111100001111000001000011000101110",
        '6' to "00110010001000011110100011000101110", '7' to "11111000010001000100010000100001000",
        '8' to "01110100011000101110100011000101110", '9' to "01110100011000101111000010001001100",
        'X' to "10001100010101000100010101000110001", 'P' to "11110100011000111110100001000010000",
        'I' to "01110001000010000100001000010001110", 'N' to "10001110011010110011100011000110001",
        'M' to "10001110111010110101100011000110001", 'O' to "01110100011000110001100011000101110",
        'U' to "10001100011000110001100011000101110", 'L' to "10000100001000010000100001000011111",
        'H' to "10001100011000111111100011000110001", 'G' to "01110100011000010111100011000101111",
        'W' to "10001100011000110101101011010101010", 'B' to "11110100011000111110100011000111110",
        'F' to "11111100001000011110100001000010000", 'Y' to "10001100010101000100001000010000100",
        'Q' to "01110100011000110001101011001001101", 'J' to "00111000100001000010000101001001100",
        'V' to "10001100011000110001100010101000100", 'Z' to "11111000010001000100010001000011111",
        ' ' to "00000000000000000000000000000000000", '-' to "00000000000000011111000000000000000",
        ':' to "00000001000010000000001000010000000", '.' to "00000000000000000000000000110001100",
        '@' to "01110100011011110101101111000001110", '/' to "00001000100001000100010001000010000",
    )

    /** The marker strip's rows: it moves along the top so a live picture is visibly live. */
    const val STRIP_Y = 16
    const val STRIP_H = 24

    private class Img(val w: Int, val h: Int) {
        val px = ByteArray(w * h * 4)

        fun set(x: Int, y: Int, r: Int, g: Int, b: Int) {
            val o = (y * w + x) * 4
            px[o] = r.toByte(); px[o + 1] = g.toByte(); px[o + 2] = b.toByte()
        }

        /** Fills [x0, x1) × [y0, y1), clipped to the image like a numpy slice. */
        fun fill(x0: Int, y0: Int, x1: Int, y1: Int, r: Int, g: Int, b: Int) {
            for (y in maxOf(0, y0) until minOf(h, y1)) for (x in maxOf(0, x0) until minOf(w, x1)) set(x, y, r, g, b)
        }
    }

    private fun drawText(img: Img, x0: Int, y: Int, text: String, scale: Int, r: Int, g: Int, b: Int) {
        var x = x0
        for (ch in text.uppercase()) {
            val glyph = GLYPHS[ch] ?: GLYPHS.getValue(' ')
            for (row in 0 until 7) for (col in 0 until 5) {
                if (glyph[row * 5 + col] == '1') {
                    img.fill(x + col * scale, y + row * scale, x + (col + 1) * scale, y + (row + 1) * scale, r, g, b)
                }
            }
            x += 6 * scale
        }
    }

    /** The pattern for a [w]×[h] screen named [label]. */
    fun make(w: Int, h: Int, label: String = "ARCDESK"): ByteArray {
        val img = Img(w, h)
        // dark blue gradient background, then a grid every 120 px (numpy: float maths, truncated to
        // uint8). Green depends only on the row and blue only on the column: work them out once.
        val green = ByteArray(h) { y -> (24.0 + (30 * y).toDouble() / h).toInt().toByte() }
        val blue = ByteArray(w) { x -> (48.0 + (60 * x).toDouble() / w).toInt().toByte() }
        val px = img.px
        for (y in 0 until h) {
            val gridRow = y % 120 == 0
            var o = y * w * 4
            for (x in 0 until w) {
                if (gridRow || x % 120 == 0) {
                    px[o] = 70; px[o + 1] = 90; px[o + 2] = 120
                } else {
                    px[o] = 18; px[o + 1] = green[y]; px[o + 2] = blue[x]
                }
                px[o + 3] = -1                                  // 255
                o += 4
            }
        }
        // border
        img.fill(0, 0, w, 4, 255, 255, 255)
        img.fill(0, h - 4, w, h, 255, 255, 255)
        img.fill(0, 0, 4, h, 255, 255, 255)
        img.fill(w - 4, 0, w, h, 255, 255, 255)
        // colour bars
        val bars = listOf(
            intArrayOf(255, 255, 255), intArrayOf(255, 255, 0), intArrayOf(0, 255, 255), intArrayOf(0, 255, 0),
            intArrayOf(255, 0, 255), intArrayOf(255, 0, 0), intArrayOf(0, 0, 255),
        )
        val bw = w / 2 / bars.size
        for ((i, c) in bars.withIndex()) img.fill(w / 4 + i * bw, h - 160, w / 4 + (i + 1) * bw, h - 40, c[0], c[1], c[2])
        // sharpness gratings: 1, 2, 3 and 4 px line pairs, vertical then horizontal
        val gx = 60
        val gy = 200
        for ((k, period) in listOf(2, 4, 6, 8).withIndex()) {
            val x0 = gx + k * 170
            val half = period / 2
            for (y in gy until minOf(h, gy + 150)) for (x in x0 until minOf(w, x0 + 150)) {
                val v = if ((x / half) % 2 == 0) 255 else 0
                img.set(x, y, v, v, v)
            }
            for (y in gy + 170 until minOf(h, gy + 320)) for (x in x0 until minOf(w, x0 + 150)) {
                val v = if ((y / half) % 2 == 0) 255 else 0
                img.set(x, y, v, v, v)
            }
        }
        // circles and cross-hairs; everything they touch is within 250 px of the centre
        val cx = (w * 0.75).toInt()
        val cy = (h * 0.42).toInt()
        for (y in maxOf(0, cy - 251) until minOf(h, cy + 252)) for (x in maxOf(0, cx - 251) until minOf(w, cx + 252)) {
            val dx = x - cx
            val dy = y - cy
            val r = sqrt((dx.toLong() * dx + dy.toLong() * dy).toDouble())
            var ring = false
            var rad = 60
            while (rad <= 240) {
                if (kotlin.math.abs(r - rad) < 1.5) ring = true
                rad += 60
            }
            if (ring || ((dx == 0 || dy == 0) && r < 250)) img.set(x, y, 255, 200, 80)
        }
        drawText(img, 60, 60, label, 10, 255, 255, 255)
        drawText(img, 60, 560, "${w}X$h", 6, 180, 220, 255)
        drawText(img, 60, 640, "THE QUICK BROWN FOX 0123456789", 3, 230, 230, 230)
        drawText(img, 60, 680, "THE QUICK BROWN FOX 0123456789", 2, 230, 230, 230)
        drawText(img, 60, 710, "THE QUICK BROWN FOX 0123456789", 1, 230, 230, 230)
        return img.px
    }

    /** Centre of the moving marker at [t] seconds on a [w]-pixel-wide pattern. */
    fun markerX(w: Int, t: Double): Int = ((sin(t * 1.3) * 0.5 + 0.5) * (w - 200)).toInt() + 100

    /**
     * Rows [STRIP_Y, STRIP_Y + STRIP_H) of [pattern] with the marker drawn at time [t]: upload these
     * each frame. Pass [into] (w × STRIP_H × 4 bytes) to reuse one array instead of allocating.
     */
    fun markerStrip(pattern: ByteArray, w: Int, t: Double, into: ByteArray = ByteArray(w * STRIP_H * 4)): ByteArray {
        val strip = pattern.copyInto(into, 0, STRIP_Y * w * 4, (STRIP_Y + STRIP_H) * w * 4)
        val x = markerX(w, t)
        for (y in 0 until STRIP_H) for (xx in maxOf(0, x - 40) until minOf(w, x + 40)) {
            val o = (y * w + xx) * 4
            strip[o] = 255.toByte(); strip[o + 1] = 80; strip[o + 2] = 80
        }
        return strip
    }
}
