package dev.arcdesk.core

import dev.arcdesk.core.PdfLayout.PageSize
import dev.arcdesk.core.PdfLayout.Rect
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A PDF's pages on a screen (execution plan 9.5): fit, scroll, pages, zoom and what to render. */
class PdfLayoutTest {
    private val letter = PageSize(612.0, 792.0)
    private fun doc(n: Int = 3) = PdfLayout(List(n) { letter }, 1920, 1080)

    /** The point of the page under screen point ([x], [y]), in points. */
    private fun under(l: PdfLayout, x: Int, y: Int): Triple<Int, Double, Double> {
        val i = l.visible().first { l.onScreen(it).let { r -> y >= r.y && y < r.bottom } }
        val r = l.onScreen(i)
        return Triple(i, (x - r.x) / l.scale, (y - r.y) / l.scale)
    }

    @Test fun pagesFitTheScreensWidthAndStackWithAGap() {
        val l = doc()
        assertEquals(1920 / 612.0, l.scale, 1e-9)
        assertEquals(1920 to 2485, l.pageSize(0))
        assertEquals(Rect(0, 2501, 1920, 2485), l.pageRect(1))
        assertEquals(3 * 2485 + 2 * 16, l.contentH)
        assertEquals(listOf(0), l.visible())
        assertEquals(Rect(0, 0, 1920, 1080), l.need(0))
        assertNull(l.need(1))
        assertEquals(Rect(0, 0, 1920, 2485), l.region(0))       // the whole page: 4.8 MP
        assertFalse(l.wider)
    }

    @Test fun scrollingShowsTheNextPageAndStopsAtTheEnds() {
        val l = doc()
        l.scrollBy(0, 2000)
        assertEquals(listOf(0, 1), l.visible())
        assertEquals(Rect(0, 0, 1920, 2000 + 1080 - 2501), l.need(1))
        assertEquals(0, l.page)                                  // a third of the way down is still page 1
        l.scrollBy(0, 200)
        assertEquals(1, l.page)
        l.scrollBy(-50, -99999)
        assertEquals(0 to 0, l.scrollX to l.scrollY)
        l.end()
        assertEquals(l.contentH - 1080, l.scrollY)
        assertEquals(2, l.page)
        l.scrollBy(0, 500)
        assertEquals(l.contentH - 1080, l.scrollY)
    }

    @Test fun pageStepsGoToPageTops() {
        val l = doc()
        l.goTo(1)
        assertEquals(2501, l.scrollY)
        assertEquals(1, l.page)
        l.step(1)
        assertEquals(5002, l.scrollY)
        assertEquals(2, l.page)
        l.step(5)
        assertEquals(2, l.page)
        l.step(-1)
        assertEquals(1, l.page)
        l.home()
        assertEquals(0, l.scrollY)
        l.step(-1)
        assertEquals(0, l.page)
    }

    @Test fun zoomKeepsThePointUnderTheAnchor() {
        val l = doc()
        l.scrollBy(0, 3000)
        val before = under(l, 700, 400)
        l.zoomTo(2.0, 700, 400)
        assertEquals(2.0, l.zoom)
        val after = under(l, 700, 400)
        assertEquals(before.first, after.first)
        assertTrue(abs(before.second - after.second) < 0.5 && abs(before.third - after.third) < 0.5, "$before then $after")
        assertTrue(l.wider)
        // back to the width: the same page
        l.fitWidth()
        assertEquals(1.0, l.zoom)
        assertEquals(0, l.scrollX)
        assertEquals(before.first, l.page)
    }

    @Test fun aZoomedInPageIsRenderedOnlyAroundWhatShows() {
        val l = doc()
        l.zoomTo(2.0, 960, 540)
        assertEquals(3840 to 4969, l.pageSize(0))                   // 19 MP: too big to hold
        assertEquals(Rect(960, 540, 1920, 1080), l.need(0))
        assertEquals(Rect(480, 0, 2880, 2160), l.region(0))
        assertTrue(l.region(0)!!.contains(l.need(0)!!))
    }

    @Test fun zoomIsBounded() {
        val l = doc()
        l.zoomTo(10.0)
        assertEquals(PdfLayout.MAX_ZOOM, l.zoom)
        l.zoomTo(0.01)
        assertEquals(PdfLayout.MIN_ZOOM, l.zoom)
        // small pages sit in the middle across; a short document in the middle down too
        val one = PdfLayout(listOf(letter), 1920, 1080)
        one.zoomTo(0.25)
        val r = one.onScreen(0)
        assertEquals((1920 - r.w) / 2, r.x)
        assertEquals((1080 - r.h) / 2, r.y)
    }

    @Test fun fitPageShowsTheWholePage() {
        val l = doc()
        l.goTo(1)
        l.fitPage()
        assertEquals(1, l.page)
        val r = l.onScreen(1)
        assertEquals(0, r.y)
        assertTrue(abs(r.h - 1080) <= 1, "page height ${r.h}")
        assertEquals((1920 - r.w) / 2, r.x)
    }

    @Test fun mixedPagesFitTheWidest() {
        val l = PdfLayout(listOf(letter, PageSize(792.0, 612.0)), 1920, 1080)
        assertEquals(1920 / 792.0, l.scale, 1e-9)
        assertEquals(1920, l.pageSize(1).first)
        val p = l.pageRect(0)
        assertEquals((1920 - p.w) / 2, p.x)
        // a document with no pages still lays out (one blank Letter page)
        assertEquals(1, PdfLayout(emptyList(), 1920, 1080).pageCount)
    }
}
