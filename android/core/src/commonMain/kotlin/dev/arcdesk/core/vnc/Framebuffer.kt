// The client-side copy of the remote desktop: ARGB pixels, the dirty region since the last upload,
// the remote cursor and the remote screen layout (index R§8.4, R§8.6, R§8.7).
package dev.arcdesk.core.vnc

data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right get() = x + w
    val bottom get() = y + h
    val area get() = w.toLong() * h
    fun isEmpty() = w <= 0 || h <= 0
    fun union(o: Rect): Rect {
        if (isEmpty()) return o
        if (o.isEmpty()) return this
        val nx = minOf(x, o.x); val ny = minOf(y, o.y)
        return Rect(nx, ny, maxOf(right, o.right) - nx, maxOf(bottom, o.bottom) - ny)
    }
    fun intersects(o: Rect) = !isEmpty() && !o.isEmpty() && x < o.right && o.x < right && y < o.bottom && o.y < bottom
}

/** One monitor of the remote desktop, from ExtendedDesktopSize (or the whole framebuffer). */
data class RemoteScreen(val id: Long, val x: Int, val y: Int, val w: Int, val h: Int, val flags: Long = 0) {
    val rect get() = Rect(x, y, w, h)
}

/** Remote cursor shape: ARGB pixels (alpha from the mask) and the hotspot. */
class CursorShape(val w: Int, val h: Int, val hotX: Int, val hotY: Int, val argb: IntArray)

class Framebuffer(width: Int, height: Int, private val maxPixels: Long = RfbLimits.MAX_PIXELS) {
    var width = width
        private set
    var height = height
        private set
    var pixels = IntArray(checkedArea(width, height))
        private set
    /** Remote monitors; one covering the whole framebuffer unless the server reports a layout. */
    var screens: List<RemoteScreen> = listOf(RemoteScreen(0, 0, 0, width, height))
        internal set
    var cursor: CursorShape? = null
        internal set
    /** Bumped whenever the size changes, so renderers know to reallocate textures. */
    var generation = 0
        private set

    private val dirtyRects = ArrayList<Rect>()

    /** Rectangles changed since the last [takeDirty], merged when there are many. */
    fun takeDirty(): List<Rect> {
        val out = ArrayList(dirtyRects)
        dirtyRects.clear()
        return out
    }

    fun markDirty(r: Rect) {
        if (r.isEmpty()) return
        dirtyRects.add(r)
        if (dirtyRects.size > 64) {                           // too many to upload one by one: merge
            val u = dirtyRects.reduce { a, b -> a.union(b) }
            dirtyRects.clear(); dirtyRects.add(u)
        }
    }

    fun resize(w: Int, h: Int) {
        val area = checkedArea(w, h)
        val old = pixels
        val ow = width
        val oh = height
        pixels = IntArray(area)
        for (y in 0 until minOf(h, oh)) old.copyInto(pixels, y * w, y * ow, y * ow + minOf(w, ow))
        width = w; height = h
        screens = listOf(RemoteScreen(0, 0, 0, w, h))       // a plain resize carries no layout; ExtendedDesktopSize sets one after
        generation++
        dirtyRects.clear()
        markDirty(Rect(0, 0, w, h))
    }

    fun requireInside(r: Rect) {
        if (r.x < 0 || r.y < 0 || r.w < 0 || r.h < 0 || r.right > width || r.bottom > height)
            throw RfbException("rectangle $r outside the ${width}x$height framebuffer")
    }

    fun fill(r: Rect, argb: Int) {
        for (y in r.y until r.bottom) pixels.fill(argb, y * width + r.x, y * width + r.right)
    }

    /** Copy [src] (same size as [dst]) within the framebuffer; overlapping regions are handled. */
    fun copy(srcX: Int, srcY: Int, dst: Rect) {
        requireInside(Rect(srcX, srcY, dst.w, dst.h))
        val rows = if (dst.y > srcY) (dst.h - 1 downTo 0) else (0 until dst.h)
        for (i in rows) {
            val s = (srcY + i) * width + srcX
            pixels.copyInto(pixels, (dst.y + i) * width + dst.x, s, s + dst.w)   // copyInto is overlap-safe
        }
    }

    fun pixel(x: Int, y: Int) = pixels[y * width + x]

    private fun checkedArea(w: Int, h: Int): Int {
        if (w < 0 || h < 0 || w > RfbLimits.MAX_DIMENSION || h > RfbLimits.MAX_DIMENSION || w.toLong() * h > maxPixels)
            throw RfbException("framebuffer size ${w}x$h is out of range")
        return w * h
    }
}
