package dev.arcdesk.app

import dev.arcdesk.app.source.UploadPlan
import dev.arcdesk.core.vnc.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class UploadPlanTest {
    private val w = 1920
    private val h = 1080

    @Test fun nothingChangedOrOutsideMeansNoUpload() {
        assertEquals(emptyList<Rect>(), UploadPlan.plan(emptyList(), w, h))
        assertEquals(emptyList<Rect>(), UploadPlan.plan(listOf(Rect(2000, 0, 50, 50), Rect(10, 10, 0, 5), Rect(-60, -60, 50, 50)), w, h))
    }

    @Test fun aFewRectanglesGoAsTheyAreClippedToTheFrame() {
        val plan = UploadPlan.plan(listOf(Rect(10, 20, 30, 40), Rect(1900, 1070, 100, 100), Rect(-5, 500, 10, 10)), w, h)
        assertEquals(listOf(Rect(10, 20, 30, 40), Rect(1900, 1070, 20, 10), Rect(0, 500, 5, 10)), plan)
    }

    @Test fun halfTheFrameOrMoreIsOneUpload() {
        val plan = UploadPlan.plan(listOf(Rect(0, 0, w, h / 4), Rect(0, h / 2, w, h / 4), Rect(5, 5, 5, 5)), w, h)
        assertEquals(listOf(Rect(0, 0, w, 3 * h / 4)), plan)
    }

    @Test fun manyScatteredChangesMergeOnAGridNotIntoTheWholeFrame() {
        // two clusters of glyph-sized changes in opposite corners: a bounding rectangle would be the whole frame
        val dirty = (0 until 40).map { Rect(8 * (it % 10), 16 * (it / 10), 8, 16) } +
            (0 until 40).map { Rect(w - 80 + 8 * (it % 10), h - 64 + 16 * (it / 10), 8, 16) }
        val plan = UploadPlan.plan(dirty, w, h)
        // the second cluster spans rows 1016..1079: cells from 960, the last one clipped at the bottom
        assertEquals(listOf(Rect(0, 0, 128, 64), Rect(1792, 960, 128, 120)), plan)
        assertCovers(dirty, plan)
    }

    @Test fun runsOfEqualExtentInNeighbouringRowsJoin() {
        // a steep diagonal: column 1 of cells in rows 1 and 2, columns 1-2 in row 3, column 2 in row 4
        val dirty = (0 until 40).map { Rect(100 + it, 100 + 5 * it, 1, 1) }
        val plan = UploadPlan.grid(dirty, w, h, 64)
        assertCovers(dirty, plan)
        assertEquals(listOf(Rect(64, 64, 64, 128), Rect(64, 192, 128, 64), Rect(128, 256, 64, 64)), plan)
    }

    @Test fun randomChangesAreAlwaysCoveredInsideTheFrameWithinTheLimit() {
        val rnd = Random(3)
        val fw = 333
        val fh = 201                                   // not a multiple of the cell: edge cells get clipped
        repeat(300) {
            val n = 1 + rnd.nextInt(200)
            val dirty = List(n) { Rect(rnd.nextInt(-20, fw + 20), rnd.nextInt(-20, fh + 20), rnd.nextInt(0, 60), rnd.nextInt(0, 60)) }
            val plan = UploadPlan.plan(dirty, fw, fh)
            assertTrue("at most ${UploadPlan.MAX_RECTS}: ${plan.size}", plan.size <= UploadPlan.MAX_RECTS)
            for (r in plan) assertTrue("$r inside", !r.isEmpty() && r.x >= 0 && r.y >= 0 && r.right <= fw && r.bottom <= fh)
            assertCovers(dirty.mapNotNull { UploadPlan.clip(it, Rect(0, 0, fw, fh)) }, plan)
        }
    }

    @Test fun theGridIsTighterThanTheBoundingRectangleForScatteredChanges() {
        val rnd = Random(9)
        val dirty = List(200) { Rect(rnd.nextInt(w), rnd.nextInt(h), 1 + rnd.nextInt(12), 1 + rnd.nextInt(20)) }
        val plan = UploadPlan.plan(dirty, w, h)
        assertCovers(dirty.mapNotNull { UploadPlan.clip(it, Rect(0, 0, w, h)) }, plan)
        assertTrue("${plan.size}", plan.size in 2..UploadPlan.MAX_RECTS)
        val area = plan.sumOf { it.area }
        assertTrue("uploads ${area * 100 / (w.toLong() * h)}% of the frame", area < 0.9 * w * h)
    }

    @Test fun whatFitsTheBudgetGoesNowTheRestLaterCutBetweenRows() {
        val a = Rect(0, 0, 100, 10)            // 4000 bytes
        val b = Rect(0, 100, 200, 50)          // 40000 bytes
        val c = Rect(500, 500, 10, 10)
        assertEquals(listOf(a, b, c) to emptyList<Rect>(), UploadPlan.take(listOf(a, b, c), 1_000_000))
        // 4000 + 12 rows of b (9600) fit in 14000; the rest of b and all of c wait
        assertEquals(
            listOf(a, Rect(0, 100, 200, 12)) to listOf(Rect(0, 112, 200, 38), c),
            UploadPlan.take(listOf(a, b, c), 14_000),
        )
    }

    @Test fun somethingAlwaysGoesEvenWithNoBudgetLeft() {
        val glyph = Rect(300, 200, 8, 16)
        assertEquals(listOf(glyph) to emptyList<Rect>(), UploadPlan.take(listOf(glyph), 0))
        val big = Rect(0, 0, 1920, 1080)
        assertEquals(listOf(Rect(0, 0, 1920, 16)) to listOf(Rect(0, 16, 1920, 1064)), UploadPlan.take(listOf(big), 0))
    }

    @Test fun takingEverythingInTurnsCoversThePlanExactly() {
        val rnd = Random(4)
        repeat(100) {
            var pending = UploadPlan.plan(List(1 + rnd.nextInt(60)) { Rect(rnd.nextInt(300), rnd.nextInt(200), 1 + rnd.nextInt(80), 1 + rnd.nextInt(80)) }, 333, 201)
            val planned = pending
            val uploaded = ArrayList<Rect>()
            var frames = 0
            while (pending.isNotEmpty()) {
                val (now, later) = UploadPlan.take(pending, rnd.nextLong(0, 40_000))
                assertTrue(now.isNotEmpty())
                uploaded += now
                pending = later
                frames++
            }
            assertEquals(planned.sumOf { it.area }, uploaded.sumOf { it.area })
            assertCovers(planned, uploaded)
        }
    }

    @Test fun resumingAtARowPutsWhatIsBelowFirstAndCutsWhatCrossesIt() {
        val a = Rect(0, 0, 100, 10)
        val b = Rect(0, 100, 200, 50)
        val c = Rect(500, 500, 10, 10)
        assertEquals(listOf(a, b, c), UploadPlan.from(listOf(a, b, c), 0))
        assertEquals(listOf(Rect(0, 120, 200, 30), c, a, Rect(0, 100, 200, 20)), UploadPlan.from(listOf(a, b, c), 120))
        assertEquals(listOf(a, b, c), UploadPlan.from(listOf(a, b, c), 2000))      // past the bottom: from the top
        val planned = listOf(a, b, c)
        for (y in listOf(5, 100, 149, 505)) {
            val r = UploadPlan.from(planned, y)
            assertEquals(planned.sumOf { it.area }, r.sumOf { it.area })
            assertCovers(planned, r)
        }
    }

    /**
     * A screen that changes all over every frame, with a budget for a tenth of it a frame (the
     * XP8's GPU against the test pattern): every row is uploaded within ten frames, over and over.
     * Planning from the top each time only ever reached the top tenth.
     */
    @Test fun aScreenChangingAllOverEveryFrameIsUploadedRoundAndRound() {
        val w = 1920
        val h = 1080
        val budget = w * 4L * (h / 10)
        val lastUpload = IntArray(h) { -1 }
        var dirty = listOf<Rect>()
        var resume = 0
        for (frame in 0 until 60) {
            dirty = dirty + Rect(0, 0, w, h)                // the producer changed everything again
            val (now, later) = UploadPlan.take(UploadPlan.from(UploadPlan.plan(dirty, w, h), resume), budget)
            for (r in now) for (y in r.y until r.bottom) lastUpload[y] = frame
            dirty = later
            resume = later.firstOrNull()?.y ?: 0
            if (frame >= 10) assertTrue("row ${lastUpload.indexOfFirst { it < frame - 10 }} not uploaded in ten frames by frame $frame", lastUpload.all { it >= frame - 10 })
        }
    }

    private fun assertCovers(dirty: List<Rect>, plan: List<Rect>) {
        for (d in dirty) for (y in d.y until d.bottom) for (x in d.x until d.right) {
            assertTrue("($x, $y) of $d not covered", plan.any { x >= it.x && x < it.right && y >= it.y && y < it.bottom })
        }
    }
}
