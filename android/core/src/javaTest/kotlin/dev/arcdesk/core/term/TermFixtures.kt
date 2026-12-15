package dev.arcdesk.core.term

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/** A terminal recording in testdata/term (made by android/testinfra/term/record.sh, execution plan 4.6). */
@Serializable
data class TermFixture(
    val name: String,
    val cols: Int,
    val rows: Int,
    val command: String,
    val notes: String = "",
    val versions: Map<String, String> = emptyMap(),
    val rawBytes: Int,
    val events: List<TermEvent>,
)

@Serializable
data class TermEvent(val offset: Int, val checkpoint: TermCheckpoint? = null, val resize: List<Int>? = null)

/** What tmux showed after [TermEvent.offset] bytes: `capture-pane -p` ([screen]) and `-e` ([ansi]). */
@Serializable
data class TermCheckpoint(
    val label: String,
    val cols: Int,
    val rows: Int,
    val cursor: List<Int>,
    val alt: Boolean,
    val cursorVisible: Boolean,
    val screen: List<String>,
    val ansi: List<String>,
)

object TermFixtures {
    val dir = File(System.getProperty("arcdesk.testdata") ?: "../../testdata", "term")
    private val json = Json { ignoreUnknownKeys = true }

    fun list(): List<TermFixture> =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }.map { json.decodeFromString(TermFixture.serializer(), it.readText()) }

    fun raw(f: TermFixture): ByteArray = GZIPInputStream(File(dir, "${f.name}.raw.gz").inputStream()).use { it.readBytes() }

    /**
     * The screen tmux showed, rebuilt by feeding its `capture-pane -e` output to a fresh terminal: the
     * text and attributes of every cell tmux printed. tmux writes DEC line drawing as ASCII between SO
     * and SI, so G1 is set to line drawing first.
     */
    fun expected(c: TermCheckpoint): Terminal {
        val t = Terminal(c.cols, c.rows, scrollbackLimit = 0)
        t.feed("\u001b)0")
        c.ansi.forEachIndexed { y, line -> t.feed("\u001b[${y + 1};1H" + fromTmux(line)) }
        return t
    }

    /** tmux 3.3a writes overline (SGR 53) as `5:3` in `capture-pane -e`; the programs sent 53. */
    private val tmuxOverline = Regex("(?<=[\\[;])5:3(?=[;m])")
    fun fromTmux(line: String) = line.replace(tmuxOverline, "53")

    /** Differences between [actual] and the checkpoint, at most a few per checkpoint, for a readable report. */
    fun compare(actual: Terminal, c: TermCheckpoint, limit: Int = 6): List<String> {
        val out = mutableListOf<String>()
        if (actual.cols != c.cols || actual.rows != c.rows) return listOf("size ${actual.cols}x${actual.rows}, expected ${c.cols}x${c.rows}")
        val expected = expected(c)
        for (y in 0 until c.rows) {
            val want = expected.line(y)
            val got = actual.line(y)
            if (want.text() != got.text()) { out += "row $y text\n      got  |${got.text()}|\n      want |${want.text()}|"; continue }
            // attributes of every cell tmux printed (it trims trailing blanks)
            val used = (0 until c.cols).lastOrNull { want.cp[it] != 0 }?.plus(1) ?: 0
            val bad = (0 until used).firstOrNull { x -> want.cp[x] != TermLine.WIDE_TAIL && want.attr[x] != got.attr[x] }
            if (bad != null) out += "row $y col $bad attributes: got ${Attr.describe(got.attr[bad])}, want ${Attr.describe(want.attr[bad])} (|${got.text()}|)"
            if (out.size >= limit) break
        }
        // tmux shows a cursor waiting to wrap one past the last column
        val x = if (actual.pendingWrap) actual.cols else actual.cursorX
        if (listOf(x, actual.cursorY) != c.cursor && listOf(actual.cursorX, actual.cursorY) != c.cursor)
            out += "cursor ${actual.cursorX},${actual.cursorY}${if (actual.pendingWrap) " (wrap pending)" else ""}, expected ${c.cursor.joinToString(",")}"
        if (actual.altScreen != c.alt) out += "alternate screen ${actual.altScreen}, expected ${c.alt}"
        if (actual.cursorVisible != c.cursorVisible) out += "cursor visible ${actual.cursorVisible}, expected ${c.cursorVisible}"
        return out
    }
}

/**
 * Checkpoints where tmux 3.3a differs from xterm and from what vttest says the screen should show.
 * tmux keeps a cursor that is waiting to wrap one past the last column, so BS and CUB from there land
 * on the last column (xterm and VTE: the one before it); and with origin mode on, DECSTBM homes tmux's
 * cursor to the top of the screen rather than of the region. For these the emulator is held to
 * vttest's own description instead.
 */
object TmuxDeviations {
    class Deviation(val reason: String, val check: (Terminal) -> List<String>)

    private fun rowText(t: Terminal, y: Int, want: String) = if (t.line(y).text() == want) emptyList() else listOf("row $y: |${t.line(y).text()}|, want |$want|")

    /** vttest 1.2: "the left/right margins should have letters in order: I i J j ... Z z" (rows 2 to 19). */
    private fun autowrapLetters(t: Terminal) = (0 until 18).flatMap { i ->
        val l = t.line(2 + i)
        val left = ('I' + i).toString(); val right = ('i' + i).toString()
        val text = l.text()
        if (text.firstOrNull()?.toString() == left && text.lastOrNull()?.toString() == right && text.length == t.cols) emptyList()
        else listOf("row ${2 + i}: |$text|, want $left at the left edge and $right at the right")
    }

    private fun checkpoint(fixture: String, label: String): TermCheckpoint =
        TermFixtures.list().first { it.name == fixture }.events.mapNotNull { it.checkpoint }.first { it.label == label }

    val byCheckpoint: Map<Pair<String, String>, Deviation> = mapOf(
        ("vttest" to "menu 1 screen 2") to Deviation("CUB from a pending wrap (the 132-column pass, clamped to 80)") { t ->
            // As tmux except column 79, where the right-hand border of +'s goes ("an unbroken border of
            // *'s and +'s around the edge"); the rest of a 132-column layout is scrambled in any 80 columns.
            val c = checkpoint("vttest", "menu 1 screen 2")
            val want = TermFixtures.expected(c)
            (0 until t.rows).flatMap { y ->
                val diff = (0 until t.cols).filter { x -> x != t.cols - 2 && t.line(y).cp[x].let { if (it == 0) 32 else it } != want.line(y).cp[x].let { if (it == 0) 32 else it } }
                if (diff.isEmpty()) emptyList() else listOf("row $y differs from tmux at columns $diff")
            }
        },
        ("vttest" to "menu 1 screen 3") to Deviation("BS from a pending wrap") { autowrapLetters(it) },
        ("vttest" to "menu 1 screen 4") to Deviation("BS from a pending wrap (132-column pass)") { autowrapLetters(it) },
        ("vttest" to "menu 2 screen 11") to Deviation("DECSTBM homes to the region when origin mode is on") { t ->
            rowText(t, 23, "Origin mode test. This line should be at the bottom of the screen.") +
                rowText(t, 22, "This line should be the one above the bottom of the screen. Push <RETURN>")
        },
    )
}

/**
 * Every recording replayed through the emulator: at each checkpoint the screen (text and attributes
 * of each cell), the cursor and the screen in use must be what tmux showed, except where
 * [TmuxDeviations] lists tmux as wrong. Runs on the JVM and on the Android target.
 */
abstract class TermFixtureReplay {
    @Test fun recordingsMatchTmux() {
        val fixtures = TermFixtures.list()
        assertTrue(fixtures.isNotEmpty(), "no recordings in ${TermFixtures.dir.absolutePath}")
        val failures = mutableListOf<String>()
        var checkpoints = 0
        for (f in fixtures) {
            val raw = TermFixtures.raw(f)
            assertTrue(raw.size == f.rawBytes, "${f.name}: ${raw.size} bytes, expected ${f.rawBytes}")
            val t = Terminal(f.cols, f.rows)
            var pos = 0
            for (e in f.events) {
                t.feed(raw, pos, e.offset - pos)
                pos = e.offset
                e.resize?.let { t.resize(it[0], it[1]) }
                val c = e.checkpoint ?: continue
                checkpoints++
                val deviation = TmuxDeviations.byCheckpoint[f.name to c.label]
                val diffs = if (deviation != null) {
                    if (TermFixtures.compare(t, c).isEmpty()) listOf("listed as a tmux deviation (${deviation.reason}) but now matches tmux")
                    else deviation.check(t)
                } else TermFixtures.compare(t, c)
                if (diffs.isNotEmpty()) failures += "${f.name} / ${c.label} (byte ${e.offset}):\n    " + diffs.joinToString("\n    ")
            }
        }
        println("replayed ${fixtures.size} terminal recordings, $checkpoints checkpoints: " + fixtures.joinToString { "${it.name} (${it.events.count { e -> e.checkpoint != null }})" })
        if (failures.isNotEmpty()) fail("${failures.size} of $checkpoints checkpoints differ from tmux:\n" + failures.joinToString("\n"))
    }

    /**
     * Every checkpoint laid out on several screens (execution plan 4.7): every rectangle inside the
     * texture, every glyph on a cell of the grid, and the text read back from the glyphs is the
     * screen's, less what is drawn as shapes (box drawing, blocks) or hidden.
     */
    @Test fun layoutOfEveryCheckpoint() {
        val grids = listOf(
            TermSizing.byLineHeight(1.0, 1.6, 16.0 / 9), TermSizing.byColumns(1.0, 1.6, 16.0 / 9, 80),
            TermSizing.byLineHeight(0.5, 2.0, 4.0 / 3, lineDeg = 0.3), TermSizing.byLineHeight(3.0, 1.0, 16.0 / 9),
        )
        val scratch = RectList()
        var layouts = 0; var shapes = 0
        for (f in TermFixtures.list()) {
            val raw = TermFixtures.raw(f)
            val t = Terminal(f.cols, f.rows)
            var pos = 0
            for (e in f.events) {
                t.feed(raw, pos, e.offset - pos); pos = e.offset
                e.resize?.let { t.resize(it[0], it[1]) }
                val c = e.checkpoint ?: continue
                for (g in grids) {
                    val l = TermLayout(g).also { it.layout(t, TermView(focused = false)) }
                    layouts++; shapes += l.shapes.size
                    val where = "${f.name} / ${c.label} on ${g.cols}×${g.rows} cells of ${g.cellW}×${g.cellH}"
                    for (list in listOf(l.backgrounds, l.shapes, l.overlay)) for (i in 0 until list.size) {
                        kotlin.test.assertTrue(list.x[i] >= 0 && list.y[i] >= 0 && list.x[i] + list.w[i] <= g.textureW && list.y[i] + list.h[i] <= g.textureH, "$where: rectangle $i outside the texture")
                    }
                    val shown = Array(minOf(t.rows, g.rows)) { arrayOfNulls<String>(minOf(t.cols, g.cols)) }
                    for (i in 0 until l.glyphs.size) {
                        val dx = l.glyphs.x[i] - g.originX; val dy = l.glyphs.y[i] - g.originY
                        kotlin.test.assertTrue(dx % g.cellW == 0 && dy % g.cellH == 0, "$where: glyph $i off the grid")
                        kotlin.test.assertNull(shown[dy / g.cellH][dx / g.cellW], "$where: two glyphs in one cell")
                        shown[dy / g.cellH][dx / g.cellW] = l.text(l.glyphs.key[i])
                    }
                    for (y in shown.indices) {
                        val line = t.line(y)
                        val want = StringBuilder(); val got = StringBuilder()
                        for (x in shown[y].indices) {
                            val cp = line.cp[x]
                            if (cp == TermLine.WIDE_TAIL) continue
                            val drawnAsShape = line.marks(x) == null && BoxDrawing.draw(cp, 0, 0, g.cellW, g.cellH, 1, -1, scratch.also { it.clear() })
                            val blank = cp <= 0 || line.attr[x] and Attr.HIDDEN != 0L || drawnAsShape
                            want.append(if (blank) " " else TermLine.codePointToString(cp) + (line.marks(x) ?: ""))
                            got.append(shown[y][x] ?: " ")
                        }
                        kotlin.test.assertEquals(want.toString().trimEnd(), got.toString().trimEnd(), "$where: row $y")
                    }
                }
            }
        }
        println("laid out $layouts screens on ${grids.size} grids; $shapes shapes")
    }

    /** SSH delivers the stream in pieces of any size: splitting it anywhere must give the same screens. */
    @Test fun recordingsSplitAnywhereGiveTheSameScreens() {
        val random = kotlin.random.Random(7)
        for (f in TermFixtures.list()) {
            val raw = TermFixtures.raw(f)
            val whole = Terminal(f.cols, f.rows)
            val pieces = Terminal(f.cols, f.rows)
            var pos = 0
            for (e in f.events) {
                whole.feed(raw, pos, e.offset - pos)
                var p = pos
                while (p < e.offset) { val n = minOf(random.nextInt(1, 8), e.offset - p); pieces.feed(raw, p, n); p += n }
                pos = e.offset
                e.resize?.let { whole.resize(it[0], it[1]); pieces.resize(it[0], it[1]) }
                val c = e.checkpoint ?: continue
                for (y in 0 until whole.rows) {
                    kotlin.test.assertEquals(whole.line(y).text(), pieces.line(y).text(), "${f.name} / ${c.label}: row $y")
                    kotlin.test.assertContentEquals(whole.line(y).attr, pieces.line(y).attr, "${f.name} / ${c.label}: row $y attributes")
                }
                kotlin.test.assertEquals(whole.cursorX to whole.cursorY, pieces.cursorX to pieces.cursorY, "${f.name} / ${c.label}: cursor")
            }
        }
    }
}
