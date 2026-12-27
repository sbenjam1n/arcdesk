// ArcDesk configuration: same JSON as desktop (~/.config/arcdesk/config.json, arcdesk/config.py).
// Keys this model doesn't know (desktop-only ones such as "present" or "hotkeys", or keys from a newer
// version) are kept in `extras` and written back unchanged, so desktop and Android can share one file.
package dev.arcdesk.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** What a screen shows: the parsed form of [ScreenConfig.source] (index R§17). */
sealed class Source {
    abstract fun format(): String
    override fun toString() = format()

    /** Desktop: a new virtual display. */
    data object Virtual : Source() { override fun format() = "virtual" }
    /** Desktop: an existing display, by name substring or numeric id ("main" for the main display). */
    data class Display(val match: String) : Source() { override fun format() = "display:$match" }
    data object Test : Source() { override fun format() = "test" }
    /** Android: the phone's own screen. */
    data object Mirror : Source() { override fun format() = "mirror" }
    /** All screens of a VNC host, or one of them when [screen] is set (0-based). */
    data class Vnc(val hostId: String, val screen: Int? = null) : Source() {
        override fun format() = "vnc:$hostId" + (screen?.let { "#$it" } ?: "")
    }
    data class Ssh(val hostId: String) : Source() { override fun format() = "ssh:$hostId" }
    data class Web(val url: String) : Source() { override fun format() = "web:$url" }
    data class Video(val uri: String) : Source() { override fun format() = "video:$uri" }
    /** Android: a PDF, by content:// or http(s) URI, file:// or absolute path, or a path in the app's files. */
    data class Pdf(val uri: String) : Source() { override fun format() = "pdf:$uri" }
    /** Android: an app running on a Shizuku virtual display. */
    data class App(val pkg: String) : Source() { override fun format() = "app:$pkg" }
    /** Anything this version can't interpret; kept verbatim so it round-trips. */
    data class Unknown(val raw: String) : Source() { override fun format() = raw }

    companion object {
        private val HOST_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

        fun parse(s: String): Source {
            val colon = s.indexOf(':')
            val kind = if (colon < 0) s else s.substring(0, colon)
            val arg = if (colon < 0) null else s.substring(colon + 1)
            return when (kind) {
                "virtual" -> if (arg == null) Virtual else Unknown(s)
                "test" -> if (arg == null) Test else Unknown(s)
                "mirror" -> if (arg == null) Mirror else Unknown(s)
                "display" -> if (!arg.isNullOrEmpty()) Display(arg) else Unknown(s)
                "vnc" -> parseVnc(arg) ?: Unknown(s)
                "ssh" -> if (arg != null && HOST_ID.matches(arg)) Ssh(arg) else Unknown(s)
                "web" -> if (!arg.isNullOrBlank()) Web(arg) else Unknown(s)
                "video" -> if (!arg.isNullOrBlank()) Video(arg) else Unknown(s)
                "pdf" -> if (!arg.isNullOrBlank()) Pdf(arg) else Unknown(s)
                "app" -> if (arg != null && PACKAGE.matches(arg)) App(arg) else Unknown(s)
                else -> Unknown(s)
            }
        }

        private fun parseVnc(arg: String?): Vnc? {
            if (arg == null) return null
            val hash = arg.lastIndexOf('#')
            val id = if (hash < 0) arg else arg.substring(0, hash)
            if (!HOST_ID.matches(id)) return null
            if (hash < 0) return Vnc(id)
            val n = arg.substring(hash + 1)
            if (n.isEmpty() || n.length > 3 || !n.all { it.isDigit() }) return null
            return Vnc(id, n.toInt())
        }
    }
}

@Serializable
data class ScreenConfig(
    val name: String = "Screen 1",
    val source: String = "virtual",
    @SerialName("width_px") val widthPx: Int = 1920,
    @SerialName("height_px") val heightPx: Int = 1080,
    val hidpi: Boolean = false,
    val refresh: Int = 60,
    val yaw: Double = 0.0,
    val pitch: Double = 0.0,
    val roll: Double = 0.0,
    val distance: Double = 1.6,
    val width: Double = 1.0,
    val curvature: Double = 0.0,
    val opacity: Double = 1.0,
    val enabled: Boolean = true,
    /** Keys this model doesn't know, written back unchanged. */
    @Transient val extras: Map<String, JsonElement> = emptyMap(),
) {
    val height get() = width * heightPx / widthPx

    val sourceSpec: Source get() = Source.parse(source)

    /** Model matrix: rotate into place, then push out to [distance] (renderer.py ScreenView.model). */
    fun model(): Mat4 = Quat.fromYawPitchRoll(rad(-yaw), rad(pitch), rad(roll)).toMat4() * Mat4.translate(0.0, 0.0, -distance)
}

@Serializable
data class Config(
    val tracker: String = "auto",
    @SerialName("imu_axes") val imuAxes: String = "",
    @SerialName("worn_threshold") val wornThreshold: Double = 0.0,
    @SerialName("fov_diagonal") val fovDiagonal: Double = 46.0,
    val mode: String = "anchored",
    @SerialName("follow_threshold") val followThreshold: Double = 18.0,
    @SerialName("follow_speed") val followSpeed: Double = 2.5,
    @SerialName("recenter_pitch") val recenterPitch: Boolean = true,
    @SerialName("predict_ms") val predictMs: Double = 16.0,
    @SerialName("jitter_deg") val jitterDeg: Double = 0.03,
    val sharpen: Double = 0.2,
    val stereo: Boolean = false,
    @SerialName("ipd_mm") val ipdMm: Double = 63.0,
    val buttons: Map<String, String> = mapOf("button" to "recenter", "wheel_double" to "mode"),
    val screens: List<ScreenConfig> = listOf(ScreenConfig()),
    // ---- Android additions (index R§15, R§16, R§17); the desktop ignores these keys.
    /** D8: typing goes to the screen you're looking at. */
    @SerialName("gaze_focus") val gazeFocus: Boolean = true,
    /** Cap the glasses' render rate in Hz (0 = the display's own rate). */
    @SerialName("refresh_cap") val refreshCap: Int = 0,
    /** Saved remote hosts. No secrets here: passwords and keys live in Keystore-encrypted storage. */
    val hosts: List<Host> = emptyList(),
    val workspaces: List<Workspace> = emptyList(),
    /** Keys this model doesn't know (desktop-only or newer), written back unchanged. */
    @Transient val extras: Map<String, JsonElement> = emptyMap(),
) {
    fun poseSettings() = PoseSettings(Mode.of(mode), followThreshold, followSpeed, recenterPitch, predictMs, jitterDeg)

    fun host(id: String): Host? = hosts.firstOrNull { it.id == id }

    /** Switch to a workspace: its screens, and its mode if it sets one. */
    fun openWorkspace(name: String): Config {
        val w = workspaces.firstOrNull { it.name == name } ?: throw NoSuchElementException("no workspace named \"$name\"")
        return copy(screens = w.screens, mode = w.mode ?: mode)
    }

    /**
     * The screens and mode as they are now, kept as the workspace [name] (execution plan 9.4): in
     * place of one with that name, else added at the end. Hosts are referred to by id, so no secret
     * goes into a workspace.
     */
    fun saveWorkspace(name: String): Config {
        val n = name.trim()
        require(n.isNotEmpty()) { "a workspace needs a name" }
        val w = Workspace(n, mode, screens)
        val i = workspaces.indexOfFirst { it.name == n }
        return copy(workspaces = if (i < 0) workspaces + w else workspaces.toMutableList().also { it[i] = w })
    }

    fun removeWorkspace(name: String): Config = copy(workspaces = workspaces.filter { it.name != name.trim() })

    /** The workspace that is open: the first whose screens are the screens now, and whose mode (if it sets one) is the mode. */
    val currentWorkspace: String?
        get() = workspaces.firstOrNull { it.screens == screens && (it.mode == null || it.mode == mode) }?.name

    /**
     * Problems that would stop screens from opening: duplicate host ids, screens that name a missing
     * host or the wrong kind of host, SSH tunnels through a non-SSH host. Empty when the config is usable.
     */
    fun problems(): List<String> {
        val out = mutableListOf<String>()
        hosts.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { out += "duplicate host id \"$it\"" }
        for (h in hosts) {
            if (h.kind !in Host.KINDS) out += "host \"${h.id}\": unknown kind \"${h.kind}\""
            if (h.viaSsh.isNotEmpty() && host(h.viaSsh)?.kind != "ssh") out += "host \"${h.id}\": via_ssh \"${h.viaSsh}\" is not an SSH host"
            if (h.wolMac.isNotBlank() && !Host.MAC.matches(h.wolMac.trim())) out += "host \"${h.id}\": wol_mac \"${h.wolMac}\" is not a MAC address"
        }
        val all = screens.map { "screen" to it } + workspaces.flatMap { w -> w.screens.map { "workspace \"${w.name}\" screen" to it } }
        for ((where, sc) in all) {
            val (id, kind) = when (val src = sc.sourceSpec) {
                is Source.Vnc -> src.hostId to "vnc"
                is Source.Ssh -> src.hostId to "ssh"
                is Source.Unknown -> { out += "$where \"${sc.name}\": unrecognised source \"${sc.source}\""; continue }
                else -> continue
            }
            val h = host(id)
            if (h == null) out += "$where \"${sc.name}\": no host \"$id\""
            else if (h.kind != kind) out += "$where \"${sc.name}\": host \"$id\" is ${h.kind}, not $kind"
        }
        return out
    }

    fun toJson(): String {
        val base = json.encodeToJsonElement(serializer(), this).jsonObject.toMutableMap()
        base["screens"] = withScreenExtras(base["screens"], screens)
        base["workspaces"] = JsonArray(base["workspaces"]!!.jsonArray.mapIndexed { i, w ->
            JsonObject(w.jsonObject + ("screens" to withScreenExtras(w.jsonObject["screens"], workspaces[i].screens)))
        })
        for ((k, v) in extras) if (k !in base) base[k] = v
        return json.encodeToString(JsonElement.serializer(), JsonObject(base))
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

        fun fromJson(s: String): Config {
            val obj = json.parseToJsonElement(s).jsonObject
            val cfg = json.decodeFromJsonElement(serializer(), obj)
            val workspacesRaw = obj["workspaces"] as? JsonArray
            return cfg.copy(
                extras = unknownKeys(obj, serializer()),
                screens = screensWithExtras(cfg.screens, obj["screens"]),
                workspaces = cfg.workspaces.mapIndexed { i, w ->
                    w.copy(screens = screensWithExtras(w.screens, (workspacesRaw?.getOrNull(i) as? JsonObject)?.get("screens")))
                },
            )
        }

        private fun unknownKeys(obj: JsonObject, ser: KSerializer<*>): Map<String, JsonElement> {
            val known = ser.descriptor.elementNames.toSet()
            return obj.filterKeys { it !in known }
        }

        private fun screensWithExtras(screens: List<ScreenConfig>, raw: JsonElement?): List<ScreenConfig> {
            val arr = raw as? JsonArray ?: return screens
            return screens.mapIndexed { i, sc ->
                val o = arr.getOrNull(i) as? JsonObject ?: return@mapIndexed sc
                sc.copy(extras = unknownKeys(o, ScreenConfig.serializer()))
            }
        }

        private fun withScreenExtras(encoded: JsonElement?, screens: List<ScreenConfig>): JsonElement =
            JsonArray(encoded!!.jsonArray.mapIndexed { i, e ->
                val o = e.jsonObject
                JsonObject(o + screens[i].extras.filterKeys { it !in o })
            })

        val PRESETS: Map<String, List<ScreenConfig>> = mapOf(
            "single" to listOf(ScreenConfig("Main")),
            "big" to listOf(ScreenConfig("Cinema", width = 2.6, distance = 2.6, curvature = 0.3)),
            "ultrawide" to listOf(ScreenConfig("Ultrawide", widthPx = 3840, width = 2.4, distance = 1.5, curvature = 1.0)),
            "triple" to listOf(ScreenConfig("Left", yaw = -38.0), ScreenConfig("Center"), ScreenConfig("Right", yaw = 38.0)),
            "stack" to listOf(ScreenConfig("Top", pitch = 17.0, distance = 1.7), ScreenConfig("Bottom", pitch = -15.0)),
            // On Android "mirror" is the phone's own screen; on the desktop it is "display:main".
            "mirror" to listOf(ScreenConfig("Mirror", source = "mirror")),
            "test" to listOf(ScreenConfig("Test", source = "test")),
        )
    }
}

/** A saved remote computer (index R§8.9, R§12). Never holds secrets. */
@Serializable
data class Host(
    /** Referenced from screen sources, as in "vnc:<id>" or "ssh:<id>". */
    val id: String,
    /** "vnc" or "ssh". */
    val kind: String = "vnc",
    val address: String = "",
    /** 0 means the protocol's default port: 5900 for VNC, 22 for SSH. */
    val port: Int = 0,
    val user: String = "",
    val label: String = "",
    /** VNC security: "auto", "none", "vnc", "ard" (macOS user login) or "vencrypt". */
    val security: String = "auto",
    /** Tunnel this VNC host through the SSH host with this id (the default way to reach VNC, R§12). */
    @SerialName("via_ssh") val viaSsh: String = "",
    /** MAC address for Wake-on-LAN, "aa:bb:cc:dd:ee:ff". */
    @SerialName("wol_mac") val wolMac: String = "",
    /**
     * SSH: typed into each new terminal once the shell starts, e.g. "tmux new -A -s main" (index SSH-10).
     * "{n}" becomes the terminal's number on this host (1, 2, ...), so "tmux new -A -s main{n}" gives
     * each screen its own session.
     */
    val command: String = "",
) {
    val effectivePort: Int get() = if (port > 0) port else if (kind == "ssh") 22 else 5900

    companion object {
        val KINDS = setOf("vnc", "ssh")
        /** A MAC address as Wake-on-LAN takes it: six hex pairs with ":" or "-" between, or none. */
        val MAC = Regex("""[0-9A-Fa-f]{2}([:-][0-9A-Fa-f]{2}){5}|[0-9A-Fa-f]{12}""")
    }
}

/** A named set of screens (and optionally a mode) that opens together, e.g. "Desk" (R§16). */
@Serializable
data class Workspace(
    val name: String,
    val mode: String? = null,
    val screens: List<ScreenConfig> = emptyList(),
)

/** Screen geometry: a port of arcdesk/render/gl.py screen_mesh. */
object Geometry {
    /**
     * Triangle-strip vertices (x, y, z, u, v) for a screen centred at the origin, facing +z.
     * curvature c in [0, 1]: cylinder radius = distance / c; arc length is preserved.
     */
    fun screenMesh(width: Double, height: Double, curvature: Double, distance: Double, segments: Int = 64): FloatArray {
        val c = curvature.coerceIn(0.0, 1.0)
        val segs = if (c > 1e-3) segments else 1
        val radius = if (c > 1e-3) distance / c else 0.0
        val out = FloatArray((segs + 1) * 2 * 5)
        var o = 0
        for (i in 0..segs) {
            val u = i.toDouble() / segs
            val s = (u - 0.5) * width
            val x: Double
            val z: Double
            if (radius != 0.0) {
                val phi = s / radius
                x = radius * kotlin.math.sin(phi); z = radius * (1 - kotlin.math.cos(phi))
            } else {
                x = s; z = 0.0
            }
            for ((y, v) in listOf(-height / 2 to 1.0, height / 2 to 0.0)) {
                out[o++] = x.toFloat(); out[o++] = y.toFloat(); out[o++] = z.toFloat(); out[o++] = u.toFloat(); out[o++] = v.toFloat()
            }
        }
        return out
    }
}

/** Remote-resolution helpers for VNC screens (index R§8.5). */
object Resolution {
    /** Pixels per degree the glasses resolve: about 1920 px across ~40 deg, so ~48 px/deg. */
    const val GLASSES_PX_PER_DEG = 48.0

    /** Angular width (degrees) of a flat screen [width] metres wide at [distance] metres. */
    fun angularWidthDeg(width: Double, distance: Double) = deg(2 * kotlin.math.atan(width / (2 * distance)))

    /**
     * The remote framebuffer size worth asking for: as many pixels as the glasses can show across the
     * screen's angular size, rounded to a multiple of 8, clamped to [minW, maxW], keeping [aspect].
     */
    fun ideal(width: Double, distance: Double, aspect: Double = 16.0 / 9.0,
              pxPerDeg: Double = GLASSES_PX_PER_DEG, minW: Int = 640, maxW: Int = 7680): Pair<Int, Int> {
        val w = (angularWidthDeg(width, distance) * pxPerDeg).coerceIn(minW.toDouble(), maxW.toDouble())
        val wi = (kotlin.math.round(w / 8) * 8).toInt()
        val hi = (kotlin.math.round(wi / aspect / 8) * 8).toInt()
        return Pair(wi, hi)
    }
}
