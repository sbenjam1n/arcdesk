package dev.arcdesk.app.source

import dev.arcdesk.core.vnc.Rect

/**
 * Which rectangles to upload for a frame's changes (execution plan 5.3). Every changed pixel is
 * covered and nothing outside the frame is. Rectangles are clipped to the frame and dropped when
 * empty. Then:
 *  - when they cover at least [MERGE_FRACTION] of the frame, one bounding rectangle (one upload);
 *  - else, up to [MAX_RECTS] are uploaded as they are;
 *  - else (many scattered changes, e.g. a VNC update of small glyphs all over the screen) they are
 *    merged on a grid: the cells they touch, as runs along each row of cells, with runs of equal
 *    extent in neighbouring rows joined. The grid starts at [CELL] pixels and coarsens until there
 *    are at most [MAX_RECTS] runs. A bounding rectangle would upload the whole frame for two
 *    changes in opposite corners; the grid keeps the upload close to what changed.
 */
object UploadPlan {
    const val MAX_RECTS = 32
    const val MERGE_FRACTION = 0.5
    const val CELL = 64
    const val MIN_ROWS = 16

    fun plan(dirty: List<Rect>, width: Int, height: Int): List<Rect> {
        val frame = Rect(0, 0, width, height)
        val clipped = dirty.mapNotNull { clip(it, frame) }
        if (clipped.isEmpty()) return emptyList()
        val area = clipped.sumOf { it.area }
        if (area >= MERGE_FRACTION * frame.area) return listOf(bounds(clipped))
        if (clipped.size <= MAX_RECTS) return clipped
        var cell = CELL
        while (cell < maxOf(width, height)) {
            val runs = grid(clipped, width, height, cell)
            if (runs.size <= MAX_RECTS) return runs
            cell *= 2
        }
        return listOf(bounds(clipped))
    }

    /**
     * [planned] reordered to start at row [y] and wrap round to the top: what lies at or below [y]
     * first (a rectangle across it is cut there), then what lies above. A source whose changes don't
     * fit a frame carries on next frame from where it stopped; planning from the top each frame
     * would never reach the bottom of a screen that changes all over every frame (a video, a scroll).
     */
    fun from(planned: List<Rect>, y: Int): List<Rect> {
        if (y <= 0) return planned
        val below = ArrayList<Rect>()
        val above = ArrayList<Rect>()
        for (r in planned) {
            when {
                r.y >= y -> below.add(r)
                r.bottom <= y -> above.add(r)
                else -> {
                    below.add(Rect(r.x, y, r.w, r.bottom - y))
                    above.add(Rect(r.x, r.y, r.w, y - r.y))
                }
            }
        }
        return below + above
    }

    /**
     * Splits [planned] into what fits in [maxBytes] now and what waits for a later frame. The
     * rectangle that doesn't fit is cut between rows. Something is always taken, even with no budget
     * left: the first rectangle, up to [minRows] rows. A typed character or a cursor goes through at
     * once, and every source keeps moving.
     */
    fun take(planned: List<Rect>, maxBytes: Long, minRows: Int = MIN_ROWS): Pair<List<Rect>, List<Rect>> {
        val now = ArrayList<Rect>()
        val later = ArrayList<Rect>()
        var used = 0L
        for (r in planned) {
            if (later.isNotEmpty()) {
                later.add(r)
                continue
            }
            val row = r.w * 4L
            if (used + row * r.h <= maxBytes) {
                now.add(r)
                used += row * r.h
                continue
            }
            var rows = ((maxBytes - used).coerceAtLeast(0) / row).toInt()
            if (now.isEmpty()) rows = maxOf(rows, minOf(minRows, r.h))
            if (rows > 0) {
                now.add(Rect(r.x, r.y, r.w, rows))
                used += row * rows
            }
            if (rows < r.h) later.add(Rect(r.x, r.y + rows, r.w, r.h - rows))
        }
        return now to later
    }

    fun clip(r: Rect, frame: Rect): Rect? {
        val x0 = maxOf(r.x, frame.x)
        val y0 = maxOf(r.y, frame.y)
        val x1 = minOf(r.right, frame.right)
        val y1 = minOf(r.bottom, frame.bottom)
        return if (x1 > x0 && y1 > y0) Rect(x0, y0, x1 - x0, y1 - y0) else null
    }

    private fun bounds(rs: List<Rect>) = rs.reduce { a, b -> a.union(b) }

    /** The cells of a [cell]-pixel grid that [rs] (inside the frame) touch, as rectangles clipped to the frame. */
    internal fun grid(rs: List<Rect>, width: Int, height: Int, cell: Int): List<Rect> {
        val cols = (width + cell - 1) / cell
        val rows = (height + cell - 1) / cell
        val hit = BooleanArray(cols * rows)
        for (r in rs) {
            for (cy in r.y / cell..(r.bottom - 1) / cell) for (cx in r.x / cell..(r.right - 1) / cell) hit[cy * cols + cx] = true
        }
        // runs of touched cells along each row of cells (first column, end column); a run that
        // continues unchanged into the next row stays open, so it becomes one taller rectangle
        val out = ArrayList<Rect>()
        var open = LinkedHashMap<Pair<Int, Int>, Int>()     // run -> the row of cells it started in
        for (cy in 0..rows) {
            val runs = LinkedHashSet<Pair<Int, Int>>()
            if (cy < rows) {
                var cx = 0
                while (cx < cols) {
                    if (!hit[cy * cols + cx]) {
                        cx++
                        continue
                    }
                    val start = cx
                    while (cx < cols && hit[cy * cols + cx]) cx++
                    runs.add(start to cx)
                }
            }
            val next = LinkedHashMap<Pair<Int, Int>, Int>()
            for ((run, firstRow) in open) {
                if (run in runs) next[run] = firstRow else out.add(cells(run, firstRow, cy, cell, width, height))
            }
            for (run in runs) if (run !in next) next[run] = cy
            open = next
        }
        return out
    }

    private fun cells(run: Pair<Int, Int>, row0: Int, row1: Int, cell: Int, width: Int, height: Int): Rect {
        val x = run.first * cell
        val y = row0 * cell
        return Rect(x, y, minOf(run.second * cell, width) - x, minOf(row1 * cell, height) - y)
    }
}
