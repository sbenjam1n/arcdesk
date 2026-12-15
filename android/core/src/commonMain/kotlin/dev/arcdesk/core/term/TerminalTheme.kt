package dev.arcdesk.core.term

/**
 * Colours for a terminal screen (index SSH-04). On see-through glasses black is transparent, so the
 * default background can be left undrawn ([backgroundAlpha] 0) or drawn as a dim panel. Text dark
 * enough to vanish against the world behind it is lifted to [minForegroundLuma].
 * Colours are 0xRRGGBB; resolved colours are 0xAARRGGBB.
 */
data class TerminalTheme(
    /** The 16 ANSI colours, 0–7 normal and 8–15 bright. */
    val palette: List<Int>,
    val foreground: Int,
    val background: Int,
    val cursor: Int,
    /** Alpha of the default background: 0 leaves it see-through. Explicit backgrounds are always opaque. */
    val backgroundAlpha: Double,
    /** Text on a see-through background is raised to at least this luma (0–1), so black text stays visible. */
    val minForegroundLuma: Double = 0.0,
    /** Bold text in colours 0–7 uses the bright version (8–15), as many terminals do. */
    val boldIsBright: Boolean = false,
    /** Faint (SGR 2) text: this much of the foreground, mixed with the background. */
    val dimFactor: Double = 0.6,
) {
    init { require(palette.size == 16) { "16 palette colours, not ${palette.size}" } }

    /** The RGB of colour [c] (see [Attr]); [default] for the default colour. */
    fun rgb(c: Int, default: Int): Int = when {
        Attr.isIndexed(c) -> indexed(Attr.index(c))
        Attr.isRgb(c) -> Attr.rgbValue(c)
        else -> default
    }

    fun indexed(i: Int): Int = when (i) {
        in 0..15 -> palette[i]
        in 16..231 -> {
            val n = i - 16
            fun level(v: Int) = if (v == 0) 0 else 55 + v * 40
            (level(n / 36) shl 16) or (level(n / 6 % 6) shl 8) or level(n % 6)
        }
        else -> (8 + (i - 232) * 10).let { (it shl 16) or (it shl 8) or it }
    }

    /**
     * Foreground and background (ARGB) for a cell with attributes [a]. [reverseVideo] is DECSCNM, which
     * swaps the default colours. Inverse, hidden, faint and bold-as-bright are applied here.
     */
    fun resolve(a: Long, reverseVideo: Boolean = false): Pair<Int, Int> = colors(a, reverseVideo).let { foregroundOf(it) to backgroundOf(it) }

    /** [resolve] without allocating: the foreground in the high 32 bits, the background in the low. */
    fun colors(a: Long, reverseVideo: Boolean = false): Long {
        val defFg = if (reverseVideo) background else foreground
        val defBg = if (reverseVideo) foreground else background
        var fgColor = Attr.fg(a)
        if (boldIsBright && a and Attr.BOLD != 0L && Attr.isIndexed(fgColor) && Attr.index(fgColor) < 8) fgColor = Attr.indexed(Attr.index(fgColor) + 8)
        var fg = rgb(fgColor, defFg)
        var bg = rgb(Attr.bg(a), defBg)
        var bgDefault = Attr.bg(a) == Attr.DEFAULT_COLOR && !reverseVideo
        if (a and Attr.INVERSE != 0L) { val t = fg; fg = bg; bg = t; bgDefault = false }
        if (a and Attr.DIM != 0L) fg = mix(fg, bg, dimFactor)
        val bgAlpha = if (bgDefault) backgroundAlpha else 1.0
        if (bgAlpha < 0.5 && minForegroundLuma > 0) fg = lift(fg, minForegroundLuma)
        if (a and Attr.HIDDEN != 0L) fg = bg
        val fgArgb = 0xFF shl 24 or fg
        val bgArgb = alpha(bgAlpha) shl 24 or bg
        return (fgArgb.toLong() shl 32) or (bgArgb.toLong() and 0xFFFFFFFFL)
    }

    /** What the screen is cleared to: the default background, see-through as far as [backgroundAlpha] says. */
    fun clearColor(reverseVideo: Boolean = false): Int =
        if (reverseVideo) 0xFF shl 24 or foreground else alpha(backgroundAlpha) shl 24 or background

    companion object {
        private val VIVID = listOf(0x000000, 0xCD3131, 0x0DBC79, 0xE5E510, 0x2472C8, 0xBC3FBC, 0x11A8CD, 0xE5E5E5,
                                   0x666666, 0xF14C4C, 0x23D18B, 0xF5F543, 0x3B8EEA, 0xD670D6, 0x29B8DB, 0xFFFFFF)

        /** The default for the glasses: no background panel, black text lifted to dark grey. */
        val SEE_THROUGH = TerminalTheme(VIVID, foreground = 0xD0D0D0, background = 0x000000, cursor = 0xFFFFFF,
                                        backgroundAlpha = 0.0, minForegroundLuma = 0.3)
        /** A dim panel behind the text, for busy surroundings. */
        val DARK_GREY = TerminalTheme(VIVID, foreground = 0xD0D0D0, background = 0x1E1E1E, cursor = 0xFFFFFF, backgroundAlpha = 0.85)
        /** An ordinary opaque terminal, for the phone's own screen. */
        val OPAQUE = TerminalTheme(VIVID, foreground = 0xD0D0D0, background = 0x000000, cursor = 0xFFFFFF, backgroundAlpha = 1.0)

        fun foregroundOf(colors: Long): Int = (colors ushr 32).toInt()
        fun backgroundOf(colors: Long): Int = colors.toInt()

        fun luma(rgb: Int): Double = (0.2126 * ((rgb shr 16) and 0xFF) + 0.7152 * ((rgb shr 8) and 0xFF) + 0.0722 * (rgb and 0xFF)) / 255.0

        private fun alpha(a: Double) = (a.coerceIn(0.0, 1.0) * 255 + 0.5).toInt()

        private fun mix(a: Int, b: Int, t: Double): Int {
            fun ch(s: Int) = (((a shr s) and 0xFF) * t + ((b shr s) and 0xFF) * (1 - t) + 0.5).toInt().coerceIn(0, 255)
            return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        /** Raises [rgb] towards white until its luma reaches [min], keeping its hue as far as possible. */
        private fun lift(rgb: Int, min: Double): Int {
            val l = luma(rgb)
            if (l >= min) return rgb
            // mix with white: luma rises linearly with the white share
            return mix(0xFFFFFF, rgb, (min - l) / (1 - l))
        }
    }
}
