package dev.arcdesk.core

import dev.arcdesk.core.usb.Frames
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The RayNeo commands and notification codes are the desktop driver's (arcdesk/devices/rayneo.py),
 * which was checked on the glasses. The first port had other values: its "2D" was the desktop's
 * 3D command.
 */
class ProtocolParityTest {
    private val py = File(Frames.repo, "arcdesk/devices/rayneo.py").readText()

    private fun pyConstants(): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (m in Regex("""(?m)^((?:[A-Z][A-Z0-9_]*)(?:, *[A-Z][A-Z0-9_]*)*) = ((?:0x[0-9A-Fa-f]+)(?:, *0x[0-9A-Fa-f]+)*)\s*$""").findAll(py)) {
            val names = m.groupValues[1].split(",").map { it.trim() }
            val values = m.groupValues[2].split(",").map { it.trim().removePrefix("0x").toInt(16) }
            names.zip(values).forEach { (n, v) -> out[n] = v }
        }
        return out
    }

    @Test fun commandsMatchTheDesktopDriver() {
        val c = pyConstants()
        val kotlin = mapOf(
            "VID" to RayNeoParser.VID, "CMD_INFO" to RayNeoParser.CMD_INFO, "CMD_IMU_ON" to RayNeoParser.CMD_IMU_ON,
            "CMD_IMU_OFF" to RayNeoParser.CMD_IMU_OFF, "CMD_3D" to RayNeoParser.CMD_3D, "CMD_2D" to RayNeoParser.CMD_2D,
            "CMD_60HZ" to RayNeoParser.CMD_60HZ, "CMD_120HZ" to RayNeoParser.CMD_120HZ,
            "TYPE_IMU" to RayNeoParser.TYPE_IMU, "TYPE_ACK" to RayNeoParser.TYPE_ACK,
        )
        assertEquals(kotlin, kotlin.keys.associateWith { c[it] })
    }

    @Test fun notificationsMatchTheDesktopDriver() {
        val block = py.substringAfter("NOTIFY = {").substringBefore("}")
        val desktop = Regex("""0x([0-9A-Fa-f]+): "(\w+)"""").findAll(block).associate { it.groupValues[1].toInt(16) to it.groupValues[2] }
        assertEquals(desktop, RayNeoParser.NOTIFY)
    }
}
