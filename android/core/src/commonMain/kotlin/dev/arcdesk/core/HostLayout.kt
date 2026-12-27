package dev.arcdesk.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What `arcdesk host` publishes at `GET /api/host` (execution plan 11.2, index R§10): the computer's
 * virtual displays, the VNC port serving each, and where each screen floats. Mode D (11.5) turns it
 * into screens with [Config.withHostLayout].
 */
@Serializable
data class HostLayout(
    val platform: String? = null,
    @SerialName("vnc_host") val vncHost: String = "127.0.0.1",
    val displays: List<Display> = emptyList(),
) {
    @Serializable
    data class Display(
        val name: String,
        @SerialName("width_px") val widthPx: Int = 1920,
        @SerialName("height_px") val heightPx: Int = 1080,
        val yaw: Double = 0.0,
        val pitch: Double = 0.0,
        val distance: Double = 1.6,
        val width: Double = 1.0,
        val curvature: Double = 0.0,
        /** Null while the display isn't served (no VNC server for it yet). */
        @SerialName("vnc_port") val vncPort: Int? = null,
    )

    companion object {
        fun fromJson(s: String): HostLayout = Config.json.decodeFromString(serializer(), s)

        /** A host id from a display's name: lower case, letters, digits and dashes. */
        fun slug(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "display" }
    }
}

/**
 * The screens of `arcdesk host` on the computer behind the SSH host [sshHostId] (Mode D, 11.5): one
 * VNC host per served display, reached through that SSH host's tunnel at the computer's own
 * [HostLayout.vncHost], and one screen per display where the layout puts it. The screens replace
 * the current ones. VNC hosts made from an earlier layout of the same SSH host go; other hosts stay.
 * Displays without a VNC port are left out (the second value names them).
 */
fun Config.withHostLayout(sshHostId: String, layout: HostLayout): Pair<Config, List<String>> {
    val ssh = host(sshHostId)
    require(ssh != null && ssh.kind == "ssh") { "no SSH host \"$sshHostId\"" }
    val served = layout.displays.filter { it.vncPort != null }
    require(served.isNotEmpty()) { "the host serves no display" }
    val prefix = "$sshHostId-"
    val made = served.map { d ->
        val id = prefix + HostLayout.slug(d.name)
        Host(id, "vnc", layout.vncHost, port = d.vncPort!!, label = d.name, security = "none", viaSsh = sshHostId) to
            ScreenConfig(d.name, "vnc:$id", widthPx = d.widthPx, heightPx = d.heightPx, yaw = d.yaw, pitch = d.pitch,
                distance = d.distance, width = d.width, curvature = d.curvature)
    }
    val ids = made.map { it.first.id }.toSet()
    require(ids.size == made.size) { "displays with the same name: ${served.map { it.name }}" }
    val kept = hosts.filter { !(it.kind == "vnc" && it.viaSsh == sshHostId && it.id.startsWith(prefix)) && it.id !in ids }
    return copy(hosts = kept + made.map { it.first }, screens = made.map { it.second }) to
        layout.displays.filter { it.vncPort == null }.map { it.name }
}
