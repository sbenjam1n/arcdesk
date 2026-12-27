package dev.arcdesk.app

import dev.arcdesk.app.tracking.BridgeSteering
import dev.arcdesk.core.Adim
import dev.arcdesk.core.PoseSettings
import dev.arcdesk.core.Vec3
import dev.arcdesk.core.deg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class BridgeSteeringTest {
    @Test fun aLeftTurnFromTheBridgeTurnsTheViewLeft() {
        ServerSocket(0).use { server ->
            val sent = thread(isDaemon = true) {
                server.accept().use { c ->
                    val out = c.getOutputStream()
                    out.write(Adim.header())
                    // 0.6 s still (the filter settles and the pose recenters after 200 samples), then
                    // 0.6 s turning left (+y, the up axis) at 0.5 rad/s: about 17 degrees
                    for (i in 1..600) {
                        val gyro = if (i > 300) Vec3(0.0, 0.5, 0.0) else Vec3.ZERO
                        out.write(Adim.imuFrame(i * 2_000_000L, gyro, Vec3(0.0, 9.80665, 0.0)))
                    }
                    out.flush()
                    Thread.sleep(500)
                }
            }
            val s = BridgeSteering("127.0.0.1", server.localPort, PoseSettings(jitterDeg = 0.0), System::nanoTime)
            s.start()
            val deadline = System.nanoTime() + 5_000_000_000L
            while (s.tracker.stats().samples < 600 && System.nanoTime() < deadline) Thread.sleep(10)
            val yaw = deg(s.view().yawPitchRoll().first)
            s.stop()
            sent.join(2000)
            assertEquals(600, s.tracker.stats().samples)
            assertEquals(1.2, s.currentDeviceSeconds, 1e-9)
            // left is positive yaw; prediction may add up to about 3 degrees past the last sample
            assertTrue("yaw $yaw", yaw in 14.0..22.0)
        }
    }
}
