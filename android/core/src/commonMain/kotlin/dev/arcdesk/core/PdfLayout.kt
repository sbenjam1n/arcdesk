package dev.arcdesk.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where a PDF's pages sit on a screen and which part of them shows (execution plan 9.5, index R§13).
 *
 * Pages are stacked top to bottom, [gap] pixels apart, each centred across. At zoom 1 the widest
 * page fits the screen's width: the size that reads well on the glasses (a Letter page's 11 pt text
 * is about 0.33° high on the default screen). Sizes are in points (1/72 inch) as the PDF gives
 * them; everything else is in the screen's pixels. Not thread-safe: the owner locks.
 */
class PdfLayout(pages: List<PageSize>, val viewW: Int, val viewH: Int, val gap: Int = 16) {
    data class PageSize(val w: Double, val h: Double)

    /** A rectangle in pixels. */
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right get() = x + w
        val bottom get() = y + h
        val area get() = w.toLong() * h

        fun contains(o: Rect) = o.x >= x && o.y >= y && o.right <= right && o.bottom <= bottom

        fun intersect(o: Rect): Rect? {
            val l = max(x, o.x)
            val t = max(y, o.y)
            val r = min(right, o.right)
            val b = min(bottom, o.bottom)
            return if (r > l && b > t) Rect(l, t, r - l, b - t) else null
        }
    }

    val pages: List<PageSize> = pages.ifEmpty { listOf(PageSize(612.0, 792.0)) }
    private val widest = this.pages.maxOf { it.w }
    private val fitScale = viewW / widest

    var zoom = 1.0
        private set
    var scrollX = 0
        private set
    var scrollY = 0
        private set

    /** Screen pixels per point. */
    val scale get() = fitScale * zoom

    // page sizes and tops at the current scale, remade when the zoom changes
    private var sizes: List<Pair<Int, Int>> = emptyList()
    private var tops: IntArray = IntArray(0)
    var contentW = 0
        private set
    var contentH = 0
        private set

    init { relayout() }

    private fun relayout() {
        val s = scale
        sizes = this.pages.map { max(1, (it.w * s).roundToInt()) to max(1, (it.h * s).roundToInt()) }
        tops = IntArray(sizes.size)
        var y = 0
        for (i in sizes.indices) {
            tops[i] = y
            y += sizes[i].second + gap
        }
        contentH = y - gap
        contentW = max(viewW, sizes.maxOf { it.first })
    }

    val pageCount get() = pages.size

    /** Page [i]'s size in pixels at the current zoom. */
    fun pageSize(i: Int): Pair<Int, Int> = sizes[i]

    /** Page [i] in content pixels (before scrolling). */
    fun pageRect(i: Int): Rect = Rect((contentW - sizes[i].first) / 2, tops[i], sizes[i].first, sizes[i].second)

    /** Content shorter than the screen is centred down it. */
    private val offsetY get() = max(0, (viewH - contentH) / 2)

    /** Page [i] on the screen (it may lie partly or wholly off it). */
    fun onScreen(i: Int): Rect = pageRect(i).let { Rect(it.x - scrollX, it.y - scrollY + offsetY, it.w, it.h) }

    private val view get() = Rect(0, 0, viewW, viewH)

    /** The pages any part of which shows, top to bottom. */
    fun visible(): List<Int> = sizes.indices.filter { onScreen(it).intersect(view) != null }

    /** The part of page [i] that shows, in the page's own pixels; null when none does. */
    fun need(i: Int): Rect? = onScreen(i).let { r -> r.intersect(view)?.let { Rect(it.x - r.x, it.y - r.y, it.w, it.h) } }

    /**
     * What to render of page [i], in its own pixels: the whole page when it fits in [budget] pixels,
     * otherwise the part that shows and half a screen around it (a zoomed-in page is too big to hold).
     */
    fun region(i: Int, budget: Long = BUDGET): Rect? {
        val whole = Rect(0, 0, sizes[i].first, sizes[i].second)
        if (whole.area <= budget) return whole
        val n = need(i) ?: return null
        return Rect(n.x - viewW / 4, n.y - viewH / 2, n.w + viewW / 2, n.h + viewH).intersect(whole)
    }

    val maxScrollX get() = max(0, contentW - viewW)
    val maxScrollY get() = max(0, contentH - viewH)
    val wider get() = maxScrollX > 0

    private fun clamp() {
        scrollX = scrollX.coerceIn(0, maxScrollX)
        scrollY = scrollY.coerceIn(0, maxScrollY)
    }

    fun scrollBy(dx: Int, dy: Int) {
        scrollX += dx
        scrollY += dy
        clamp()
    }

    /**
     * The page being read: the last when scrolled to the end, otherwise the one under a line a third
     * of the way down the screen (in a gap, the page after it).
     */
    val page: Int get() {
        if (scrollY >= maxScrollY && visible().isNotEmpty()) return visible().last()
        val line = scrollY - offsetY + viewH / 3
        val i = tops.indexOfLast { it <= line }.coerceAtLeast(0)
        return if (line >= tops[i] + sizes[i].second && i + 1 < sizes.size) i + 1 else i
    }

    fun goTo(i: Int) {
        val p = i.coerceIn(0, sizes.size - 1)
        scrollY = tops[p]
        clamp()
    }

    fun step(pages: Int) = goTo(page + pages)
    fun home() = goTo(0)
    fun end() { scrollY = maxScrollY }

    /** Zooms to [z] (kept within [MIN_ZOOM], [MAX_ZOOM]) about the screen point ([ax], [ay]), which stays put. */
    fun zoomTo(z: Double, ax: Int = viewW / 2, ay: Int = viewH / 2) {
        // zooming in then out comes back to exactly the width (0.8 × 1.25 is not quite 1 in floating point)
        val nz = z.coerceIn(MIN_ZOOM, MAX_ZOOM).let { if (kotlin.math.abs(it - 1.0) < 1e-6) 1.0 else it }
        if (nz == zoom) return
        // the point of the page under the anchor, in points
        val cy = ay + scrollY - offsetY
        var i = tops.indexOfLast { it <= cy }.coerceAtLeast(0)
        if (cy >= tops[i] + sizes[i].second && i + 1 < sizes.size) i++
        val r = pageRect(i)
        val px = (ax + scrollX - r.x) / scale
        val py = ((cy - r.y) / scale).coerceIn(0.0, pages[i].h)
        zoom = nz
        relayout()
        val nr = pageRect(i)
        scrollX = (nr.x + px * scale - ax).roundToInt()
        scrollY = (nr.y + py * scale - ay + offsetY).roundToInt()
        clamp()
    }

    fun zoomBy(f: Double, ax: Int = viewW / 2, ay: Int = viewH / 2) = zoomTo(zoom * f, ax, ay)

    /** Back to the width of the screen, keeping the reading place. */
    fun fitWidth() = zoomTo(1.0, viewW / 2, 0)

    /** The page being read, whole on the screen. */
    fun fitPage() {
        val p = page
        val z = min(1.0, viewH / (pages[p].h * fitScale)).coerceAtLeast(MIN_ZOOM)
        zoomTo(z, viewW / 2, 0)
        goTo(p)
    }

    companion object {
        const val MIN_ZOOM = 0.25
        const val MAX_ZOOM = 4.0
        /** Pixels of one page held at once: 12 MP is a Letter page at 1.5× the width of a 1920-pixel screen. */
        const val BUDGET = 12_000_000L
    }
}
