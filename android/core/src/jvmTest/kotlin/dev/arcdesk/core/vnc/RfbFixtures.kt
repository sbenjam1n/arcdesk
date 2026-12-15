package dev.arcdesk.core.vnc

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One recorded session in testdata/rfb (execution plan 3.12). */
@Serializable
data class RfbFixture(
    val name: String,
    val server: String,
    val encodings: List<Int>,
    val jpegQuality: Int? = null,
    val compressLevel: Int? = null,
    /** Server messages after the handshake. */
    val messages: Long,
    val width: Int,
    val height: Int,
    val screens: Int,
    /** SHA-256 of the final framebuffer (ARGB ints, big-endian). */
    val sha256: String,
    val serverBytes: Int,
    val encodingsSeen: Map<String, Long>,
    val notes: String = "",
)

object RfbFixtures {
    val dir = File(System.getProperty("arcdesk.testdata") ?: "../../testdata", "rfb")
    private val json = Json { prettyPrint = true; encodeDefaults = false }
    private val serializer = ListSerializer(RfbFixture.serializer())

    fun list(d: File = dir): List<RfbFixture> =
        File(d, "fixtures.json").takeIf { it.isFile }?.let { json.decodeFromString(serializer, it.readText()) } ?: emptyList()

    fun save(d: File, all: List<RfbFixture>) = File(d, "fixtures.json").writeText(json.encodeToString(serializer, all.sortedBy { it.name }) + "\n")

    fun serverBytes(f: RfbFixture, d: File = dir): ByteArray =
        RfbRecording.decode(GZIPInputStream(File(d, "${f.name}.rfbrec.gz").inputStream()).use { it.readBytes() }).serverBytes()

    fun sha256(px: IntArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(px.size * 4)
        for (i in px.indices) { val v = px[i]; b[4 * i] = (v ushr 24).toByte(); b[4 * i + 1] = (v ushr 16).toByte(); b[4 * i + 2] = (v ushr 8).toByte(); b[4 * i + 3] = v.toByte() }
        return md.digest(b).joinToString("") { "%02x".format(it) }
    }

    /** A client set up as the fixture's was, so it offers the same encodings and accepts what was sent. */
    fun client(f: RfbFixture, t: RfbTransport, maxPixels: Long = RfbLimits.MAX_PIXELS) = RfbClient(
        t, password = { "arcdesk1" }, preferred = f.encodings,
        jpeg = ImageIoJpegDecoder.takeIf { f.jpegQuality != null }, jpegQuality = f.jpegQuality, compressLevel = f.compressLevel,
        maxPixels = maxPixels,
    )
}

/** Replays every recorded session with no server: same messages, same final framebuffer. */
class RfbFixtureReplayTest {
    @Test fun everyRecordedSessionReplaysToTheSameFramebuffer() {
        val fixtures = RfbFixtures.list()
        assertTrue(fixtures.isNotEmpty(), "no fixtures in ${RfbFixtures.dir.absolutePath}")
        for (f in fixtures) {
            val t = ReplayTransport(RfbFixtures.serverBytes(f))
            val c = RfbFixtures.client(f, t)
            c.handshake()
            repeat(f.messages.toInt()) { c.readMessage() }
            assertTrue(t.consumedAll, "${f.name}: ${t.position} bytes read of the recording")
            assertEquals(f.width to f.height, c.fb.width to c.fb.height, f.name)
            assertEquals(f.screens, c.fb.screens.size, f.name)
            assertEquals(f.sha256, RfbFixtures.sha256(c.fb.pixels), "${f.name}: final framebuffer differs")
            c.close()
        }
        println("replayed ${fixtures.size} sessions: " + fixtures.joinToString { "${it.name} (${it.messages} msgs)" })
    }
}

/**
 * Records sessions against a live server from android/testinfra/vnc into testdata/rfb. Runs only when
 * ARCDESK_RFB_CAPTURE_DIR is set: `android/testinfra/vnc/run-integration.sh --capture`.
 */
class RfbFixtureCapture {
    private val out = System.getenv("ARCDESK_RFB_CAPTURE_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    private val server = System.getenv("ARCDESK_VNC_SERVER")
    private val kind = System.getenv("ARCDESK_VNC_KIND") ?: "xvnc"
    private val exec = System.getenv("ARCDESK_VNC_EXEC")
    private val version = System.getenv("ARCDESK_VNC_VERSION") ?: kind

    private class Session(val name: String, val kinds: Set<String>, val encodings: List<Int>, val jpegQuality: Int? = null,
                          val compressLevel: Int? = null, val notes: String = "", val action: (RfbClient, Capture) -> Unit = { _, _ -> })

    private val all = listOf(
        // (each session is a full 1920x1080 frame or more, about 100-300 KB gzipped, so the set is kept small)
        Session("default", setOf("xvnc"), RfbClient.DEFAULT_ENCODINGS, notes = "default encodings: ZRLE"),
        Session("tight-jpeg", setOf("xvnc", "x11vnc"), listOf(Encoding.TIGHT), jpegQuality = 6, notes = "Tight with JPEG quality 6"),
        Session("tight-lossless-c9", setOf("x0vncserver"), listOf(Encoding.TIGHT), compressLevel = 9, notes = "lossless Tight, compression 9"),
        Session("zlib", setOf("x11vnc"), listOf(Encoding.ZLIB), notes = "Zlib"),
        Session("copyrect", setOf("xvnc"), RfbClient.DEFAULT_ENCODINGS, notes = "a window moved: CopyRect") { c, cap ->
            cap.sh("xdotool search --class xterm windowmove 200 140")
            cap.follow(c, 1500)
        },
        Session("layout", setOf("xvnc"), RfbClient.DEFAULT_ENCODINGS, notes = "SetDesktopSize to three screens") { c, cap ->
            c.setDesktopSize(5760, 1080, (0 until 3).map { RemoteScreen(it + 1L, it * 1920, 0, 1920, 1080) })
            c.requestUpdate()                        // the answer comes inside an update, so one must be requested
            while (c.lastResizeStatus == null) { cap.waitForUpdate(c); c.requestUpdate() }
            cap.follow(c, 800)
        },
        Session("continuous", setOf("xvnc", "x0vncserver"), RfbClient.DEFAULT_ENCODINGS, notes = "continuous updates, fences, a ping") { c, _ ->
            c.enableContinuousUpdates()
            val end = System.currentTimeMillis() + 2000
            while (System.currentTimeMillis() < end) c.readMessage()
            c.pingFence()
            while (c.lastRttMs == null) c.readMessage()
            c.enableContinuousUpdates(false)
            while (c.readMessage() != ServerEvent.EndOfContinuousUpdates) Unit
        },
    )

    inner class Capture {
        fun sh(cmd: String) {
            val q = "'" + cmd.replace("'", "'\\''") + "'"
            val p = ProcessBuilder("sh", "-c", "$exec sh -c $q").redirectErrorStream(true).start()
            p.inputStream.readBytes(); p.waitFor(30, TimeUnit.SECONDS)
        }
        fun waitForUpdate(c: RfbClient): ServerEvent.Update { while (true) { val e = c.readMessage(); if (e is ServerEvent.Update) return e } }
        fun follow(c: RfbClient, ms: Long) {
            val end = System.nanoTime() + ms * 1_000_000
            c.requestUpdate()
            while (System.nanoTime() < end) { waitForUpdate(c); c.requestUpdate() }
            waitForUpdate(c)                     // answer the last request, so no update is left half-read
        }
    }

    @Test fun capture() {
        if (out == null || server == null) return
        out.mkdirs()
        val cap = Capture()
        val fixtures = RfbFixtures.list(out).associateBy { it.name }.toMutableMap()
        for (s in all.filter { kind in it.kinds }) {
            val (host, port) = server.split(":")
            val rec = RecordingTransport(SocketTransport(host, port.toInt(), readTimeoutMs = 10_000))
            val c = RfbClient(rec, password = { System.getenv("VNC_PASSWORD") }, preferred = s.encodings,
                              jpeg = ImageIoJpegDecoder.takeIf { s.jpegQuality != null }, jpegQuality = s.jpegQuality, compressLevel = s.compressLevel)
            try {
                c.handshake()
                c.placePointer(1000, 800)
                var covered = 0L
                c.requestUpdate(incremental = false)
                while (covered < c.fb.width.toLong() * c.fb.height) { covered += cap.waitForUpdate(c).changedArea; c.requestUpdate() }
                cap.waitForUpdate(c)
                s.action(c, cap)
            } finally {
                c.close()
                // undo what the session changed on the server
                if (s.name == "copyrect") cap.sh("xdotool search --class xterm windowmove 60 60")
                if (s.name == "layout") restoreLayout(cap)
            }
            val name = "$kind-${s.name}"
            val file = File(out, "$name.rfbrec.gz")
            GZIPOutputStream(file.outputStream()).use { it.write(rec.recording.encode()) }
            fixtures[name] = RfbFixture(name, version, s.encodings, s.jpegQuality, s.compressLevel, c.messages, c.fb.width, c.fb.height,
                c.fb.screens.size, RfbFixtures.sha256(c.fb.pixels), rec.recording.serverBytes().size,
                c.encodingsSeen.entries.associate { Encoding.name(it.key) to it.value }, s.notes)
            println("captured $name: ${c.messages} messages, ${rec.recording.serverBytes().size} server bytes, ${file.length()} bytes gzipped")
        }
        RfbFixtures.save(out, fixtures.values.toList())
    }

    private fun restoreLayout(cap: Capture) {
        val (host, port) = server!!.split(":")
        val c = RfbClient(SocketTransport(host, port.toInt(), readTimeoutMs = 10_000), password = { System.getenv("VNC_PASSWORD") })
        c.handshake()
        c.setDesktopSize(1920, 1080, listOf(RemoteScreen(1, 0, 0, 1920, 1080)))
        c.requestUpdate(incremental = false)
        while (c.fb.width != 1920) { cap.waitForUpdate(c); c.requestUpdate() }
        c.close()
    }
}
