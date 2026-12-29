package dev.arcdesk.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import dev.arcdesk.core.Slider

fun View.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** The panel's colours (the desktop panel's). */
object Colours {
    const val BG = 0xFF0E1116.toInt()
    const val CARD = 0xFF161B22.toInt()
    const val LINE = 0xFF2A313C.toInt()
    const val TEXT = 0xFFE6E9EE.toInt()
    const val DIM = 0xFF8B95A5.toInt()
    const val ACCENT = 0xFF4CC2FF.toInt()
    const val OK = 0xFF3FB950.toInt()
    const val WARN = 0xFFF0883E.toInt()
    const val MAP = 0xFF0A0D12.toInt()
}

/**
 * One of the panel's numbers: its label, a slider in [Slider.step]s, and the value. [onChange]
 * hears the user's changes only, not [set]'s. The slider's tag is [tag], for the tests to find it.
 */
@SuppressLint("ViewConstructor")     // built in code only, never from a layout file
class SliderRow(context: Context, val slider: Slider, tag: String, private val onChange: (Double) -> Unit) : LinearLayout(context) {
    private val value = TextView(context)
    val bar = SeekBar(context)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply { text = slider.label; setTextColor(Colours.DIM) }, LayoutParams(dp(96), LayoutParams.WRAP_CONTENT))
        bar.max = slider.steps
        bar.tag = tag
        bar.contentDescription = slider.label
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                val v = slider.valueAt(progress)
                value.text = slider.format(v)
                if (fromUser) onChange(v)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        addView(bar, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        value.gravity = Gravity.END
        value.setTextColor(Colours.TEXT)
        addView(value, LayoutParams(dp(56), LayoutParams.WRAP_CONTENT))
    }

    /** Shows [v]; one outside the slider's range (a screen dragged on the map) shows as it is, the bar at its end. */
    fun set(v: Double) {
        bar.progress = slider.stepOf(v)
        value.text = slider.format(if (v < slider.min || v > slider.max) v else slider.snap(v))
    }
}
