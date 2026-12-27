package dev.arcdesk.core.net

import dev.arcdesk.core.Host
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Wake-on-LAN (execution plan 5.11, index R§8.9): the magic packet, six 0xFF bytes and then the
 * MAC address sixteen times, sent by UDP to the broadcast addresses of the networks the phone is
 * on, and to the host's own address (which reaches it through a router that still knows it).
 */
object WakeOnLan {
    const val PORT = 9

    /** "aa:bb:cc:dd:ee:ff", "aa-bb-cc-dd-ee-ff" or "aabbccddeeff" as six bytes. */
    fun parseMac(s: String): ByteArray {
        val t = s.trim()
        require(Host.MAC.matches(t)) { "not a MAC address: \"$s\"" }
        val hex = t.replace(":", "").replace("-", "")
        return ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun magicPacket(mac: ByteArray): ByteArray {
        require(mac.size == 6) { "a MAC address has 6 bytes" }
        return ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { mac[it % 6] }
    }

    /** The limited broadcast address and each IPv4 network's own broadcast address. */
    fun broadcastTargets(): List<InetAddress> {
        val out = linkedSetOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        runCatching {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (a in nif.interfaceAddresses) if (a.address is Inet4Address) a.broadcast?.let { out += it }
            }
        }
        return out.toList()
    }

    /**
     * Sends the magic packet for [mac] to each of [targets] on [port]. Returns how many were sent;
     * a target that can't be reached (no route) is skipped.
     */
    fun send(mac: String, targets: List<InetAddress>, port: Int = PORT): Int {
        val packet = magicPacket(parseMac(mac))
        var sent = 0
        DatagramSocket().use { s ->
            s.broadcast = true
            for (t in targets) {
                if (runCatching { s.send(DatagramPacket(packet, packet.size, t, port)) }.isSuccess) sent++
            }
        }
        return sent
    }
}
