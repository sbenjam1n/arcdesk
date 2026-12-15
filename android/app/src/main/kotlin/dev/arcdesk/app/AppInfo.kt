package dev.arcdesk.app

import dev.arcdesk.core.vnc.Encoding
import dev.arcdesk.core.vnc.RfbClient

object AppInfo {
    fun summary(): String =
        "ArcDesk for Android\n\nVNC encodings: " + RfbClient.DEFAULT_ENCODINGS.joinToString { Encoding.name(it) }
}
