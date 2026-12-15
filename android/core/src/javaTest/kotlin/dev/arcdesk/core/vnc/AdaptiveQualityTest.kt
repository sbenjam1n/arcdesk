package dev.arcdesk.core.vnc

import java.io.DataInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [AdaptiveQuality] on a scripted session: what it sends when the controller moves (3.10). */
class AdaptiveQualityTest {
    /** Client messages: SetEncodings lists and fence flags, in order. */
    private fun messages(b: ByteArray): List<Any> {
        val i = DataInputStream(b.inputStream())
        val out = mutableListOf<Any>()
        while (i.available() > 0) when (val type = i.readUnsignedByte()) {
            2 -> { i.readByte(); out.add(List(i.readUnsignedShort()) { i.readInt() }) }
            248 -> { i.skipBytes(3); val flags = i.readInt(); i.skipBytes(i.readUnsignedByte()); out.add("fence $flags") }
            else -> error("unexpected client message $type")
        }
        return out
    }

    private fun session(jpeg: Boolean): Pair<RfbClient, ScriptedTransport> {
        val t = ScriptedTransport(Srv().handshake38None().toByteArray())
        val c = RfbClient(t, jpeg = if (jpeg) JpegDecoder { _, _, _, _ -> } else null)
        c.handshake()
        t.sent.reset()
        return c to t
    }

    private fun update(bytes: Long, wireMs: Double) = ServerEvent.Update(1, false, false, 640L * 480, bytes, (wireMs * 1e6).toLong())

    @Test fun losslessFirstThenJpegWhenTheLinkIsSlow() {
        val (c, t) = session(jpeg = true)
        var now = 0.0
        val aq = AdaptiveQuality(c, clock = { now })
        aq.start()
        // 100 kB in 400 ms is 2 Mbit/s: JPEG quality 4
        repeat(3) { now += 500.0; aq.onEvent(update(100_000, 400.0)) }
        val sent = messages(t.sent.toByteArray())
        assertEquals(2, sent.size, "$sent")
        val lossless = sent[0] as List<*>
        assertEquals(Encoding.ZRLE, lossless.first())
        assertTrue(lossless.none { it as Int in Encoding.QUALITY_LEVEL_0..Encoding.QUALITY_LEVEL_0 + 9 }, "lossless offers no JPEG quality")
        val jpeg = sent[1] as List<*>
        assertEquals(Encoding.TIGHT, jpeg.first())
        assertTrue(Encoding.QUALITY_LEVEL_0 + 4 in jpeg, "$jpeg")
        assertEquals(3, aq.controller.level)
        assertEquals(1.5, aq.updateRate, 1e-9)                  // 3 updates in the last 2 s
    }

    @Test fun withoutAJpegDecoderItOnlyMeasures() {
        val (c, t) = session(jpeg = false)
        var now = 0.0
        val aq = AdaptiveQuality(c, clock = { now })
        aq.start()
        repeat(3) { now += 500.0; aq.onEvent(update(100_000, 400.0)) }
        assertEquals(emptyList(), messages(t.sent.toByteArray()))
        assertEquals(2.0, aq.controller.throughputMbps!!, 1e-9)
    }

    @Test fun pingsOnlyServersThatHaveFences() {
        val (c, t) = session(jpeg = true)
        var now = 0.0
        val aq = AdaptiveQuality(c, clock = { now })
        repeat(5) { now += 600.0; aq.onEvent(update(1_000, 1.0)) }
        assertEquals(emptyList(), messages(t.sent.toByteArray()), "no fences to a server without them")
        c.serverSupports += Encoding.FENCE
        repeat(5) { now += 600.0; aq.onEvent(update(1_000, 1.0)) }
        assertEquals(5, messages(t.sent.toByteArray()).count { it == "fence ${RfbClient.FENCE_REQUEST.toInt()}" })
    }
}
