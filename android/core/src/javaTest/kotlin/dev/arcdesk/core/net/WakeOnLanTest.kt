package dev.arcdesk.core.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WakeOnLanTest {
    private val mac = byteArrayOf(0x02, 0x00, 0x5e, 0x10, 0x00, 0xA1.toByte())

    @Test fun macAddressesInTheUsualSpellings() {
        assertContentEquals(mac, WakeOnLan.parseMac("02:00:5e:10:00:a1"))
        assertContentEquals(mac, WakeOnLan.parseMac(" 02-00-5E-10-00-A1 "))
        assertContentEquals(mac, WakeOnLan.parseMac("02005e1000a1"))
        for (bad in listOf("", "02:00:5e:10:00", "02:00:5e:10:00:a1:ff", "02:00-5e:10:00:zz", "02005e1000a")) {
            assertFailsWith<IllegalArgumentException>(bad) { WakeOnLan.parseMac(bad) }
        }
    }

    @Test fun theMagicPacketIsSixFFsThenTheAddressSixteenTimes() {
        val p = WakeOnLan.magicPacket(mac)
        assertEquals(102, p.size)
        assertTrue(p.take(6).all { it == 0xFF.toByte() })
        for (k in 0 until 16) assertContentEquals(mac, p.copyOfRange(6 + k * 6, 12 + k * 6))
    }

    @Test fun itIsSentByUdpToEachTarget() {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { listener ->
            listener.soTimeout = 2000
            val sent = WakeOnLan.send("02:00:5e:10:00:a1", listOf(InetAddress.getLoopbackAddress()), listener.localPort)
            assertEquals(1, sent)
            val buf = ByteArray(200)
            val got = DatagramPacket(buf, buf.size)
            listener.receive(got)
            assertContentEquals(WakeOnLan.magicPacket(mac), buf.copyOf(got.length))
        }
        assertTrue(WakeOnLan.broadcastTargets().first().hostAddress == "255.255.255.255")
    }
}
