package dev.arcdesk.app.display

import android.hardware.display.DisplayManager
import android.view.Display

/** Reads Android's displays into [DisplayInfo] for [DisplayChooser]. */
object AndroidDisplays {
    fun info(d: Display): DisplayInfo = DisplayInfo(
        id = d.displayId,
        name = d.name,
        presentation = (d.flags and Display.FLAG_PRESENTATION) != 0,
        currentModeId = d.mode.modeId,
        modes = d.supportedModes.map { DisplayMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) },
    )

    fun all(dm: DisplayManager): List<DisplayInfo> = dm.displays.map(::info)
}
