package dev.arcdesk.core

import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bridge client against a fake `arcdesk imu-bridge` speaking the same ADIM stream. */
class BridgeTrackerTest {
    /** Serves [connections] clients in turn: a header, [n] IMU frames 2 ms apart, and pongs. */
    private fun fakeBridge(server: ServerSocket, n: Int, connections: Int) = thread(isDaemon = true) {
        repeat(connections) {
            server.accept().use { c ->
                val out = c.getOutputStream()
                out.write(Adim.header(mapOf()))
                out.flush()
                val pinger = thread(isDaemon = true) {       // answer pings with pongs, as the bridge does
                    val input = java.io.DataInputStream(c.getInputStream())
                    try {
                        while (true) {                       // raw frames, no header: kind, length, time, payload
                            val head = ByteArray(Adim.FRAME_HEADER)
                            input.readFully(head)
                            val payload = ByteArray(head[1].toInt() and 0xFF)
                            input.readFully(payload)
                            if (head[0].toInt() == Adim.PING && payload.size == 8) {
                                val clientNs = java.nio.ByteBuffer.wrap(payload).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
                                synchronized(out) {
                                    out.write(Adim.frame(Adim.PONG, 0, longs = longArrayOf(clientNs, 0)))
                                    out.flush()
                                }
                            }
                        }
                    } catch (_: java.io.IOException) {
                    }
                }
                for (i in 1..n) synchronized(out) {
                    out.write(Adim.imuFrame(i * 2_000_000L, Vec3(0.0, 0.1 * i, 0.0), Vec3(0.0, 9.8, 0.0)))
                    if (i % 50 == 0) out.flush()
                }
                synchronized(out) { out.flush() }
                Thread.sleep(400)                           // long enough for a ping or two
                pinger.interrupt()
            }
        }
    }

    @Test fun samplesArriveWithDeviceIntervalsAndPingsMeasureTheRoundTrip() {
        ServerSocket(0).use { server ->
            val got = CopyOnWriteArrayList<ImuSample>()
            val events = CopyOnWriteArrayList<String>()
            val t = BridgeTracker("127.0.0.1", server.localPort, pingIntervalMs = 50, retryMs = 100)
            fakeBridge(server, 200, connections = 1)
            t.start { o ->
                when (o) {
                    is TrackerOutput.Imu -> got += o.sample
                    is TrackerOutput.Event -> events += o.name
                    else -> {}
                }
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while ((got.size < 200 || t.stats().rttCount == 0) && System.nanoTime() < deadline) Thread.sleep(10)
            t.stop()
            assertEquals(200, got.size)
            assertEquals(0.002, got[0].dt)                       // nominal for the first
            assertTrue(got.drop(1).all { kotlin.math.abs(it.dt - 0.002) < 1e-12 })
            assertEquals(0.1 * 200, got.last().gyro.y, 1e-5)
            assertEquals(9.8, got.last().accel.y, 1e-5)
            assertTrue(got.zipWithNext().all { (a, b) -> b.tHost >= a.tHost }, "arrival times in order")
            val st = t.stats()
            assertEquals(200, st.samples)
            assertEquals(0.4, st.lastDeviceSeconds, 1e-9)
            assertTrue(st.rttCount > 0 && st.rttP95Ms >= 0 && st.rttP95Ms < 1000, "rtt ${st.rttP95Ms}")
            assertTrue("connected" in events)
        }
    }

    @Test fun itReconnectsWhenTheBridgeGoesAway() {
        ServerSocket(0).use { server ->
            val got = CopyOnWriteArrayList<ImuSample>()
            val t = BridgeTracker("127.0.0.1", server.localPort, pingIntervalMs = 50, retryMs = 50)
            fakeBridge(server, 10, connections = 2)
            t.start { o -> if (o is TrackerOutput.Imu) got += o.sample }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (got.size < 20 && System.nanoTime() < deadline) Thread.sleep(10)
            t.stop()
            assertEquals(20, got.size)
            assertEquals(2, t.stats().connects)
            assertEquals(0.002, got[10].dt)                      // a new stream starts afresh
        }
    }

    @Test fun nothingListeningIsReportedAndRetried() {
        val port = ServerSocket(0).use { it.localPort }           // closed again: nothing listens there
        val t = BridgeTracker("127.0.0.1", port, retryMs = 50)
        t.start { }
        Thread.sleep(300)
        t.stop()
        val st = t.stats()
        assertEquals(0, st.connects)
        assertTrue(st.lastError?.contains("Connect") == true, "${st.lastError}")
    }

    @Test fun addresses() {
        assertEquals("127.0.0.1" to 7701, BridgeTracker.parseAddress(""))
        assertEquals("127.0.0.1" to 7701, BridgeTracker.parseAddress("on"))
        assertEquals("127.0.0.1" to 7800, BridgeTracker.parseAddress("7800"))
        assertEquals("10.0.2.2" to 7701, BridgeTracker.parseAddress("10.0.2.2:7701"))
    }
}
