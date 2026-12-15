package dev.arcdesk.core.vnc

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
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
    fun client(f: RfbFixture, t: RfbTransport, jpeg: JpegDecoder, maxPixels: Long = RfbLimits.MAX_PIXELS) = RfbClient(
        t, password = { "arcdesk1" }, preferred = f.encodings,
        jpeg = jpeg.takeIf { f.jpegQuality != null }, jpegQuality = f.jpegQuality, compressLevel = f.compressLevel,
        maxPixels = maxPixels,
    )
}

/**
 * Replays every recorded session with no server: same messages, same final framebuffer. Runs on the
 * JVM (ImageIO for JPEG) and on the Android target under Robolectric (BitmapFactory for JPEG).
 */
abstract class RfbFixtureReplay {
    abstract val jpeg: JpegDecoder

    @Test fun everyRecordedSessionReplaysToTheSameFramebuffer() {
        val fixtures = RfbFixtures.list()
        assertTrue(fixtures.isNotEmpty(), "no fixtures in ${RfbFixtures.dir.absolutePath}")
        for (f in fixtures) {
            val t = ReplayTransport(RfbFixtures.serverBytes(f))
            val c = RfbFixtures.client(f, t, jpeg)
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

