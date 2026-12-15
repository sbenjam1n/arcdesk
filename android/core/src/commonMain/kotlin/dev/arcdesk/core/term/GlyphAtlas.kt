package dev.arcdesk.core.term

import kotlin.math.max
import kotlin.math.min

/**
 * Which glyphs are in the atlas texture, and where (index SSH-03). Every glyph of a monospaced font
 * fits a cell, so the texture is cut into shelves of equal slots: one cell wide, or two for wide
 * characters, each with [margin] pixels all round for strokes that overhang the cell (italics, some
 * symbols). The renderer rasterizes a glyph into its slot the first time it is placed, with the cell's
 * top-left at ([slotX] + [margin], [slotY] + [margin]), and draws the whole slot over the cell, the
 * margin overlapping the neighbours.
 *
 * When the atlas is full, the glyph drawn least recently gives up its slot; a glyph drawn in the
 * current frame never does, so [allocate] can fail, and the renderer then needs a bigger atlas.
 *
 * Per frame: [beginFrame]; for each glyph, [lookup], and if that gives -1, [allocate] and rasterize.
 */
class GlyphAtlas(val width: Int, val height: Int, val cellW: Int, val cellH: Int, val margin: Int = defaultMargin(cellW)) {
    val slotH = cellH + 2 * margin
    fun slotWidth(wide: Boolean) = (if (wide) 2 * cellW else cellW) + 2 * margin

    private val shelfCount = height / slotH
    /** Per shelf: -1 unused, 0 narrow, 1 wide. */
    private val shelfKind = IntArray(shelfCount) { -1 }
    private val shelfFill = IntArray(shelfCount)
    private var nextShelf = 0
    private val openShelf = intArrayOf(-1, -1)

    private val index = HashMap<Long, Int>()
    private var keys = LongArray(64)
    private var xs = IntArray(64)
    private var ys = IntArray(64)
    private var wides = BooleanArray(64)
    private var lastUsed = IntArray(64)
    private var frame = 0

    /** Slots handed out so far. */
    var slots = 0; private set
    /** Glyphs that lost their slot to another. */
    var evictions = 0; private set
    val glyphCount: Int get() = index.size

    init { require(cellW > 0 && cellH > 0 && margin >= 0) { "bad cell size" } }

    fun beginFrame() { frame++ }

    /** The slot holding [key], or -1; marks it drawn in this frame. */
    fun lookup(key: Long): Int {
        val s = index[key] ?: return -1
        lastUsed[s] = frame
        return s
    }

    /** A slot for [key], which the caller must now rasterize into; -1 if every slot of its width is drawn in this frame. */
    fun allocate(key: Long, wide: Boolean = GlyphKey.isWide(key)): Int {
        require(key !in index) { "already in the atlas" }
        val s = newSlot(wide).takeIf { it >= 0 } ?: evict(wide)
        if (s < 0) return -1
        keys[s] = key
        index[key] = s
        lastUsed[s] = frame
        return s
    }

    fun slotX(slot: Int) = xs[slot]
    fun slotY(slot: Int) = ys[slot]
    fun isWide(slot: Int) = wides[slot]
    fun keyAt(slot: Int) = keys[slot]

    /** Forgets every glyph (a new font size or face): the texture is redrawn as glyphs are placed again. */
    fun clear() {
        index.clear(); slots = 0; nextShelf = 0; evictions = 0
        shelfKind.fill(-1); shelfFill.fill(0); openShelf.fill(-1)
    }

    private fun newSlot(wide: Boolean): Int {
        val kind = if (wide) 1 else 0
        val sw = slotWidth(wide)
        val perShelf = width / sw
        if (perShelf == 0) return -1
        var shelf = openShelf[kind]
        if (shelf < 0 || shelfFill[shelf] >= perShelf) {
            if (nextShelf >= shelfCount) return -1
            shelf = nextShelf++
            shelfKind[shelf] = kind
            openShelf[kind] = shelf
        }
        val s = slots++
        if (s == keys.size) grow()
        xs[s] = shelfFill[shelf]++ * sw
        ys[s] = shelf * slotH
        wides[s] = wide
        return s
    }

    private fun evict(wide: Boolean): Int {
        var best = -1
        for (s in 0 until slots) {
            if (wides[s] != wide || lastUsed[s] >= frame) continue
            if (best < 0 || lastUsed[s] < lastUsed[best]) best = s
        }
        if (best >= 0) { index.remove(keys[best]); evictions++ }
        return best
    }

    private fun grow() {
        val n = keys.size * 2
        keys = keys.copyOf(n); xs = xs.copyOf(n); ys = ys.copyOf(n); wides = wides.copyOf(n); lastUsed = lastUsed.copyOf(n)
    }

    companion object {
        fun defaultMargin(cellW: Int) = max(1, cellW / 4)

        /**
         * An atlas for [grid]'s cells with room for about [narrow] glyphs one cell wide and [wide] two
         * cells wide: ASCII in four styles plus box drawing and accents fits in 1024. Power-of-two sides.
         */
        fun forGrid(grid: TermGrid, narrow: Int = 1024, wide: Int = 128, maxTexture: Int = TermSizing.MAX_TEXTURE): GlyphAtlas {
            val m = defaultMargin(grid.cellW)
            val sw = grid.cellW + 2 * m
            val sh = grid.cellH + 2 * m
            val w = min(maxTexture, pow2(max(sw * 32, 2 * grid.cellW + 2 * m)))
            val perNarrow = max(1, w / sw)
            val perWide = max(1, w / (2 * grid.cellW + 2 * m))
            val shelves = (narrow + perNarrow - 1) / perNarrow + (wide + perWide - 1) / perWide
            val h = min(maxTexture, pow2(shelves * sh))
            return GlyphAtlas(w, h, grid.cellW, grid.cellH, m)
        }

        private fun pow2(v: Int): Int { var p = 1; while (p < v) p = p shl 1; return p }
    }
}
