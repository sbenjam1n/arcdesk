package dev.arcdesk.app.display

/**
 * Which display is the glasses, and which of its modes to use (execution plan 5.1, R§6).
 * Plain data so the rules are unit-tested on the JVM; [AndroidDisplays] fills it from Android.
 */
data class DisplayMode(val id: Int, val width: Int, val height: Int, val refreshHz: Float) {
    val aspect: Float get() = width.toFloat() / height
    override fun toString() = "${width}x$height@${"%.1f".format(refreshHz)}"
}

data class DisplayInfo(
    val id: Int,
    val name: String,
    /** Android marks displays suited to a `Presentation` with FLAG_PRESENTATION. */
    val presentation: Boolean,
    val currentModeId: Int,
    val modes: List<DisplayMode>,
) {
    val currentMode: DisplayMode? get() = modes.firstOrNull { it.id == currentModeId }
}

object DisplayChooser {
    /** Android's built-in screen. It is never the glasses. */
    const val DEFAULT_DISPLAY = 0

    /** Name fragments of glasses ArcDesk knows (lower case). The RayNeo Air shows as "SmartGlasses" on macOS. */
    val GLASSES_NAMES = listOf("smartglasses", "rayneo", "xreal", "nreal")

    fun looksLikeGlasses(name: String): Boolean = name.lowercase().let { n -> GLASSES_NAMES.any { it in n } }

    /**
     * The start of the names of displays ArcDesk makes itself (web pages, the phone's mirror). The
     * mirror's is a presentation display, bigger than the glasses: drawing the glasses' picture on it
     * would feed the picture back into itself.
     */
    const val OWN_PREFIX = "arcdesk-"

    /**
     * The display to draw on, or null when there is none. Order: the display the user picked before
     * ([rememberedName]), then known glasses, then any other presentation display; ties go to the larger one.
     */
    fun chooseDisplay(displays: List<DisplayInfo>, rememberedName: String? = null): DisplayInfo? =
        displays.filter { it.id != DEFAULT_DISPLAY && it.presentation && !it.name.startsWith(OWN_PREFIX) }
            .maxWithOrNull(
                compareBy<DisplayInfo> { rememberedName != null && it.name == rememberedName }
                    .thenBy { looksLikeGlasses(it.name) }
                    .thenBy { it.currentMode?.let { m -> m.width.toLong() * m.height } ?: 0L }
                    .thenByDescending { it.id },          // stable: the first one Android listed
            )

    /**
     * The mode to ask for: 2D wants a 16:9-ish mode (1920×1080 on the glasses), stereo wants the
     * side-by-side one (3840×1080, after the RayNeo stereo command). Most pixels first, then the
     * highest refresh rate. Falls back to the current mode when no mode fits the shape.
     */
    fun chooseMode(display: DisplayInfo, stereo: Boolean = false): DisplayMode? {
        val fits = display.modes.filter { if (stereo) it.aspect >= 3f else it.aspect < 2.5f }
        return fits.maxWithOrNull(compareBy<DisplayMode> { it.width.toLong() * it.height }.thenBy { it.refreshHz })
            ?: display.currentMode
    }
}
